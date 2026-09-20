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

import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandClaimService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandPolicy;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandSettlement;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.identity.IdentityDispatchResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityOutcome;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProfile;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderUnavailableException;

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

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Redeems a verified-address code and atomically starts the provider email-change command. */
@Service
public class EmailChangeVerificationService {

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final long ROOT_FRESHNESS_SECONDS = 5 * 60;

    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final EmailChangeRequestRepository requests;
    private final CrmEmailReservationRepository reservations;
    private final EmailChangeCodes codes;
    private final SessionPolicy sessionPolicy;
    private final SessionLifecycleService sessionLifecycle;
    private final IdentityCommandService identityCommands;
    private final AuditAppendService audit;
    private final Clock clock;

    public EmailChangeVerificationService(CrmUserRepository users, CrmSessionRepository sessions,
            EmailChangeRequestRepository requests, CrmEmailReservationRepository reservations, EmailChangeCodes codes,
            SessionPolicy sessionPolicy, SessionLifecycleService sessionLifecycle, IdentityCommandService identityCommands,
            AuditAppendService audit, Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.requests = requests;
        this.reservations = reservations;
        this.codes = codes;
        this.sessionPolicy = sessionPolicy;
        this.sessionLifecycle = sessionLifecycle;
        this.identityCommands = identityCommands;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(noRollbackFor = EmailChangeVerificationException.class)
    public EmailChangeRequest verify(SessionIdentity identity, UUID userId, UUID requestId, String code) {
        Objects.requireNonNull(identity, "identity");
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        CrmUser user = users.findAllByIdForUpdate(List.of(userId)).stream().findFirst()
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));
        CrmSession session = sessions.findByOriginJtiForUpdate(identity.originJti())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.SESSION_UNKNOWN));
        if (!session.userId().equals(userId) || !session.cognitoSub().equals(identity.subject())
                || !session.authenticatedAt().equals(identity.authenticatedAt().truncatedTo(ChronoUnit.MICROS))) {
            throw new ActorAuthorizationException(DenialReason.SESSION_IDENTITY_MISMATCH);
        }
        EmailChangeRequest request = requests.findByIdForUpdate(requestId)
                .filter(found -> found.userId().equals(userId))
                .orElseThrow(() -> new UserNotFoundException(userId));
        boolean codeMatches = codes.matches(requestId, code, request.verificationCodeHash());
        if (isReplay(request, session, codeMatches)) {
            return request;
        }
        requireLiveSession(session, user, now);
        if (user.role() == Role.ROOT_ADMIN && !identity.authenticatedAt().plusSeconds(ROOT_FRESHNESS_SECONDS).isAfter(now)) {
            throw new ReauthenticationRequiredException();
        }
        if (request.status() != EmailChangeStatus.PENDING) {
            throw new IllegalStateException("email change is not pending");
        }
        if (!request.expiresAt().isAfter(now)) {
            request.expire(now);
            releasePendingReservation(requestId);
            throw new EmailChangeVerificationException("VERIFICATION_EXPIRED");
        }
        if (!codeMatches) {
            if (request.recordFailedAttempt(now) >= MAX_FAILED_ATTEMPTS) {
                request.fail(now);
                releasePendingReservation(requestId);
                audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_EMAIL_CHANGE_ACTIVATED, requestId.toString()),
                        AuditAction.USER_EMAIL_CHANGE_ACTIVATED, AuditOutcome.FAILED, request.initiatedByUserId(), userId,
                        CorrelationId.fresh(), AuditPayload.empty());
            }
            throw new EmailChangeVerificationException(request.status() == EmailChangeStatus.FAILED
                    ? "VERIFICATION_ATTEMPTS_EXHAUSTED" : "VERIFICATION_CODE_INVALID");
        }
        request.beginApplying(now);
        user.beginCredentialTransition(requestId, CredentialTransitionType.EMAIL_CHANGE, now);
        sessionLifecycle.terminateAllForUser(userId, SessionTerminationReason.EMAIL_CHANGE_ACTIVATED);
        identityCommands.enqueue(userId, IdentityCommandType.ACTIVATE_EMAIL,
                IdentityCommandKey.forRequest(IdentityCommandType.ACTIVATE_EMAIL, userId, requestId.toString()));
        return request;
    }

    private static boolean isReplay(EmailChangeRequest request, CrmSession session, boolean codeMatches) {
        return codeMatches && (request.status() == EmailChangeStatus.APPLYING || request.status() == EmailChangeStatus.COMPLETED
                || request.status() == EmailChangeStatus.FAILED) && session.status() == SessionStatus.TERMINATED
                && session.terminationReason() == SessionTerminationReason.EMAIL_CHANGE_ACTIVATED;
    }

    private void requireLiveSession(CrmSession session, CrmUser user, Instant now) {
        if (sessionPolicy.evaluate(session.status(), session.authenticatedAt(), session.lastActivityAt(), now).permitsAccess()
                && user.status() == AccountStatus.ACTIVE && user.credentialTransitionId() == null) {
            return;
        }
        throw new ActorAuthorizationException(DenialReason.SESSION_TERMINATED);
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
