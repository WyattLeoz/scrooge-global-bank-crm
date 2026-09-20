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

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;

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
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Starts a verified email-change request and commits its delivery instruction atomically. */
@Service
public class EmailChangeRequestService {

    private static final long CODE_VALIDITY_SECONDS = 30 * 60;
    private static final long ROOT_FRESHNESS_SECONDS = 5 * 60;

    private final MutationAuthorizationService authorization;
    private final EmailChangeRequestRepository requests;
    private final CrmEmailReservationRepository reservations;
    private final NotificationOutboxRepository notifications;
    private final EmailChangeCodes codes;
    private final AuditAppendService audit;
    private final Clock clock;

    public EmailChangeRequestService(MutationAuthorizationService authorization, EmailChangeRequestRepository requests,
            CrmEmailReservationRepository reservations, NotificationOutboxRepository notifications,
            EmailChangeCodes codes, AuditAppendService audit, Clock clock) {
        this.authorization = authorization;
        this.requests = requests;
        this.reservations = reservations;
        this.notifications = notifications;
        this.codes = codes;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public EmailChangeRequest request(Actor actor, UUID targetId, String email, String requestKey, CorrelationId correlation) {
        AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.REQUEST_EMAIL_CHANGE, targetId);
        CrmUser target = authorized.target();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (authorized.actor().role() == Role.ROOT_ADMIN
                && authorized.actor().id().equals(target.id())
                && !actor.session().authenticatedAt().plusSeconds(ROOT_FRESHNESS_SECONDS).isAfter(now)) {
            throw new ReauthenticationRequiredException();
        }
        if (target.status() != AccountStatus.ACTIVE || target.credentialTransitionId() != null) {
            throw new IllegalStateException("email changes require an active target without a credential transition");
        }
        String normalized = CrmUser.normalizeEmail(email);
        AuditIdempotencyKey auditKey = AuditIdempotencyKey.forRequest(AuditAction.USER_EMAIL_CHANGE_REQUESTED, requestKey);
        var replay = requests.findByUserIdAndInitiationIdempotencyKeyForUpdate(target.id(), auditKey.value());
        if (replay.isPresent()) {
            return replay.get();
        }
        if (normalized.equals(target.emailNormalized())) {
            throw new IllegalArgumentException("email change must use a different address");
        }
        Instant expiresAt = now.plusSeconds(CODE_VALIDITY_SECONDS);
        var current = requests.findCurrentByUserIdForUpdate(target.id());
        if (current.isPresent()) {
            EmailChangeRequest existing = current.get();
            if (existing.status() == EmailChangeStatus.PENDING && existing.expiresAt().isAfter(now)
                    && normalized.equals(existing.proposedEmailNormalized())) {
                String code = codes.codeFor(existing.id(), expiresAt);
                existing.reissue(codes.verificationHash(existing.id(), code), expiresAt, now);
                notifications.saveAndFlush(NotificationOutbox.pending(
                        NotificationType.EMAIL_CHANGE_CODE, existing.id(), NotificationKey.codeFor(existing.id(), expiresAt), now));
                audit.append(auditKey,
                        AuditAction.USER_EMAIL_CHANGE_REQUESTED, AuditOutcome.SUCCEEDED, authorized.actor().id(), target.id(),
                        correlation, AuditPayload.empty());
                return existing;
            }
            if (existing.status() == EmailChangeStatus.PENDING) {
                existing.expire(now);
                releasePendingReservation(existing.id());
            } else {
                throw new IllegalStateException("an email change is already in progress");
            }
        }
        var existingReservation = reservations.findByEmailNormalizedForUpdate(normalized);
        if (existingReservation.isPresent() && existingReservation.get().pendingRequestId() != null) {
            CrmEmailReservation reservation = existingReservation.get();
            requests.findByIdForUpdate(reservation.pendingRequestId())
                    .filter(other -> other.status() == EmailChangeStatus.PENDING && !other.expiresAt().isAfter(now))
                    .ifPresent(other -> {
                        other.expire(now);
                        releasePendingReservation(other.id());
                    });
            existingReservation = reservations.findByEmailNormalizedForUpdate(normalized);
        }
        if (existingReservation.isPresent() && (!existingReservation.get().userId().equals(target.id())
                || existingReservation.get().pendingRequestId() != null)) {
            throw new EmailUnavailableException();
        }

        UUID requestId = UUID.randomUUID();
        String code = codes.codeFor(requestId, expiresAt);
        EmailChangeRequest request = requests.saveAndFlush(EmailChangeRequest.pending(
                requestId, target.id(), authorized.actor().id(), email, codes.verificationHash(requestId, code), expiresAt, now, auditKey));
        if (existingReservation.isPresent()) {
            existingReservation.get().claimRetainedFor(request.id());
        } else {
            reservations.saveAndFlush(CrmEmailReservation.pending(normalized, target.id(), request.id(), now));
        }
        notifications.saveAndFlush(NotificationOutbox.pending(
                NotificationType.EMAIL_CHANGE_CODE, request.id(), NotificationKey.codeFor(request.id(), expiresAt), now));
        audit.append(auditKey,
                AuditAction.USER_EMAIL_CHANGE_REQUESTED, AuditOutcome.SUCCEEDED, authorized.actor().id(), target.id(),
                correlation, AuditPayload.empty());
        return request;
    }

    private void releasePendingReservation(UUID requestId) {
        reservations.findByPendingRequestIdForUpdate(requestId).ifPresent(reservation -> {
            if (reservation.retainedBeforePending()) {
                reservation.releasePending(requestId);
            } else {
                reservations.delete(reservation);
            }
        });
    }
}
