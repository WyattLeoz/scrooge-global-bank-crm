package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.notification.NotificationClaimService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationDispatchService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationKey;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutbox;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutboxRepository;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutcome;
import com.scrooge.crm.usermanagement.domain.notification.NotificationPort;
import com.scrooge.crm.usermanagement.domain.notification.NotificationResult;
import com.scrooge.crm.usermanagement.domain.notification.NotificationStatus;
import com.scrooge.crm.usermanagement.domain.notification.NotificationType;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditDenialReason;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import com.scrooge.crm.usermanagement.domain.audit.AuditRedriveService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Applies the CRM half of a provider-confirmed email change in the command settlement transaction. */
@Service
public class EmailChangeFinalisationService {

    private final CrmUserRepository users;
    private final EmailChangeRequestRepository requests;
    private final CrmEmailReservationRepository reservations;
    private final NotificationOutboxRepository notifications;
    private final AuditAppendService audit;
    private final Clock clock;

    public EmailChangeFinalisationService(CrmUserRepository users, EmailChangeRequestRepository requests,
            CrmEmailReservationRepository reservations, NotificationOutboxRepository notifications,
            AuditAppendService audit, Clock clock) {
        this.users = users;
        this.requests = requests;
        this.reservations = reservations;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean succeed(UUID userId) {
        CrmUser user = lockedUser(userId);
        UUID requestId = user.credentialTransitionId();
        if (requestId == null) {
            return false;
        }
        EmailChangeRequest request = lockedApplyingRequest(user, requestId);
        if (request == null) {
            return false;
        }
        CrmEmailReservation reservation = reservations.findByPendingRequestIdForUpdate(requestId)
                .filter(row -> row.userId().equals(userId) && row.emailNormalized().equals(request.proposedEmailNormalized()))
                .orElseThrow(() -> new IllegalStateException("email-change reservation is missing"));
        Instant now = now();
        String previousEmail = user.email();
        reservation.releasePending(requestId);
        user.changeLoginEmail(request.proposedEmail(), now);
        user.clearCredentialTransition(requestId, now);
        request.complete(previousEmail, now);
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_EMAIL_CHANGE_ACTIVATED, requestId.toString()),
                AuditAction.USER_EMAIL_CHANGE_ACTIVATED, AuditOutcome.SUCCEEDED, request.initiatedByUserId(), userId,
                CorrelationId.fresh(), AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.EMAIL, previousEmail, user.email()))));
        NotificationKey noticeKey = NotificationKey.changedNoticeFor(requestId);
        if (notifications.findByIdempotencyKey(noticeKey.value()).isEmpty()) {
            notifications.saveAndFlush(NotificationOutbox.pending(NotificationType.EMAIL_CHANGED_NOTICE, requestId, noticeKey, now));
        }
        return true;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean fail(UUID userId, String failureCode) {
        CrmUser user = lockedUser(userId);
        UUID requestId = user.credentialTransitionId();
        if (requestId == null) {
            return false;
        }
        EmailChangeRequest request = lockedApplyingRequest(user, requestId);
        if (request == null) {
            return false;
        }
        Instant now = now();
        reservations.findByPendingRequestIdForUpdate(requestId).ifPresent(reservation -> {
            if (reservation.retainedBeforePending()) {
                reservation.releasePending(requestId);
            } else {
                reservations.delete(reservation);
            }
        });
        request.fail(now);
        user.clearCredentialTransition(requestId, now);
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_EMAIL_CHANGE_ACTIVATED, requestId.toString()),
                AuditAction.USER_EMAIL_CHANGE_ACTIVATED, AuditOutcome.FAILED, request.initiatedByUserId(), userId,
                CorrelationId.fresh(), AuditPayload.empty());
        return true;
    }

    private CrmUser lockedUser(UUID userId) {
        return users.findAllByIdForUpdate(List.of(userId)).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("email change references no user"));
    }

    private EmailChangeRequest lockedApplyingRequest(CrmUser user, UUID requestId) {
        if (!requestId.equals(user.credentialTransitionId()) || user.credentialTransitionType() != CredentialTransitionType.EMAIL_CHANGE) {
            return null;
        }
        return requests.findByIdForUpdate(requestId)
                .filter(request -> request.userId().equals(user.id()) && request.status() == EmailChangeStatus.APPLYING)
                .orElse(null);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
