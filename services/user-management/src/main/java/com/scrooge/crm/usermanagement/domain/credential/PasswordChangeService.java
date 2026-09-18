package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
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
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Controlled synchronous password replacement for the token's own user. */
@Service
public class PasswordChangeService {
    private static final long FRESHNESS_SECONDS = 5 * 60;

    private final IdentityProviderPort provider;
    private final PasswordTransitionTransaction transitions;

    public PasswordChangeService(IdentityProviderPort provider, PasswordTransitionTransaction transitions) {
        this.provider = provider;
        this.transitions = transitions;
    }

    public void change(SessionIdentity identity, String newPassword, CorrelationId correlationId) {
        Objects.requireNonNull(newPassword, "newPassword");
        PasswordTransition transition = transitions.begin(identity);
        CredentialOperationResult providerResult = provider.setPermanentPassword(transition.userId(), newPassword);
        switch (providerResult.outcome()) {
            case SUCCEEDED -> provider.signOutEverywhere(transitions.complete(transition.id(), identity, correlationId));
            case PASSWORD_POLICY_REJECTED -> {
                transitions.reject(transition.id());
                throw new PasswordPolicyException();
            }
            case TRANSIENT_FAILURE -> throw new IdentityProviderUnavailableException(providerResult.code());
            default -> {
                transitions.reject(transition.id());
                throw new IllegalStateException("password replacement rejected");
            }
        }
    }

    /** Settles a marker after a fresh Cognito authentication made an uncertain outcome safe to close. */
    public void completePendingTransition(SessionIdentity identity, CorrelationId correlationId) {
        transitions.completeAfterFreshAuthentication(identity, correlationId);
    }

    /** Transactional pieces are isolated so the provider call never holds a DB transaction. */
    @Service
    public static class PasswordTransitionTransaction {
        private final CrmUserRepository users;
        private final CrmSessionRepository sessions;
        private final SessionPolicy sessionPolicy;
        private final SessionLifecycleService lifecycle;
        private final AuditAppendService audit;
        private final Clock clock;

        public PasswordTransitionTransaction(CrmUserRepository users, CrmSessionRepository sessions, SessionPolicy sessionPolicy,
                SessionLifecycleService lifecycle, AuditAppendService audit, Clock clock) {
            this.users = users;
            this.sessions = sessions;
            this.sessionPolicy = sessionPolicy;
            this.lifecycle = lifecycle;
            this.audit = audit;
            this.clock = clock;
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public PasswordTransition begin(SessionIdentity identity) {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            CrmUser user = users.findByCognitoSubForUpdate(identity.subject())
                    .orElseThrow(() -> new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));
            CrmSession session = sessions.findByOriginJtiForUpdate(identity.originJti())
                    .orElseThrow(() -> new ActorAuthorizationException(DenialReason.SESSION_UNKNOWN));
            if (!session.userId().equals(user.id()) || !session.cognitoSub().equals(identity.subject())
                    || !session.authenticatedAt().equals(identity.authenticatedAt().truncatedTo(ChronoUnit.MICROS))
                    || !sessionPolicy.evaluate(session.status(), session.authenticatedAt(), session.lastActivityAt(), now).permitsAccess()
                    || !user.permitsProtectedAccess()) {
                throw new ActorAuthorizationException(DenialReason.SESSION_TERMINATED);
            }
            if (!identity.authenticatedAt().plusSeconds(FRESHNESS_SECONDS).isAfter(now)) {
                throw new ReauthenticationRequiredException();
            }
            UUID id = UUID.randomUUID();
            user.beginCredentialTransition(id, CredentialTransitionType.PASSWORD_CHANGE, now);
            return new PasswordTransition(id, user.id());
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public UUID complete(UUID transitionId, SessionIdentity identity, CorrelationId correlationId) {
            CrmUser user = users.findByCredentialTransitionIdForUpdate(transitionId)
                    .orElseThrow(() -> new IllegalStateException("password transition user disappeared"));
            UUID userId = user.id();
            user.clearCredentialTransition(transitionId, clock.instant().truncatedTo(ChronoUnit.MICROS));
            lifecycle.terminateAllForUser(userId, SessionTerminationReason.PASSWORD_CHANGED);
            audit.append(AuditIdempotencyKey.forSession(AuditAction.PASSWORD_CHANGED, identity), AuditAction.PASSWORD_CHANGED,
                    AuditOutcome.SUCCEEDED, userId, userId, correlationId, AuditPayload.empty());
            return userId;
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void reject(UUID transitionId) {
            CrmUser user = users.findByCredentialTransitionIdForUpdate(transitionId)
                    .orElseThrow(() -> new IllegalStateException("password transition user disappeared"));
            user.clearCredentialTransition(transitionId, clock.instant().truncatedTo(ChronoUnit.MICROS));
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void completeAfterFreshAuthentication(SessionIdentity identity, CorrelationId correlationId) {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            CrmUser user = users.findByCognitoSubForUpdate(identity.subject())
                    .orElseThrow(() -> new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));
            if (user.credentialTransitionId() == null || user.credentialTransitionType() != CredentialTransitionType.PASSWORD_CHANGE
                    || user.credentialTransitionStartedAt() == null
                    || !identity.authenticatedAt().truncatedTo(ChronoUnit.MICROS)
                            .isAfter(user.credentialTransitionStartedAt())) {
                throw new IllegalStateException("no password transition eligible for completion");
            }
            UUID transitionId = user.credentialTransitionId();
            lifecycle.terminateAllForUser(user.id(), SessionTerminationReason.PASSWORD_CHANGED);
            user.clearCredentialTransition(transitionId, now);
            audit.append(AuditIdempotencyKey.forRequest(AuditAction.PASSWORD_CHANGED, "recovered:" + transitionId),
                    AuditAction.PASSWORD_CHANGED, AuditOutcome.SUCCEEDED, user.id(), user.id(), correlationId,
                    AuditPayload.empty());
        }
    }

    private record PasswordTransition(UUID id, UUID userId) {
    }
}
