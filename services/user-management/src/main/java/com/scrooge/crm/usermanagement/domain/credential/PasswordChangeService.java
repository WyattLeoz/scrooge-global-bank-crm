package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;

import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;

import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;

import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;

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
                throw new ProblemException(Problem.PASSWORD_POLICY_REJECTED);
            }
            case TRANSIENT_FAILURE -> throw new ProblemException(Problem.IDENTITY_PROVIDER_UNAVAILABLE, providerResult.code());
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
                throw new ProblemException(Problem.REAUTHENTICATION_REQUIRED);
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
            lifecycle.terminateAllForUser(user, SessionTerminationReason.PASSWORD_CHANGED);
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
            lifecycle.terminateAllForUser(user, SessionTerminationReason.PASSWORD_CHANGED);
            user.clearCredentialTransition(transitionId, now);
            audit.append(AuditIdempotencyKey.forRequest(AuditAction.PASSWORD_CHANGED, "recovered:" + transitionId),
                    AuditAction.PASSWORD_CHANGED, AuditOutcome.SUCCEEDED, user.id(), user.id(), correlationId,
                    AuditPayload.empty());
        }
    }

    private record PasswordTransition(UUID id, UUID userId) {
    }
}
