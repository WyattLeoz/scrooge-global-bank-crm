package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.session.*;

import com.scrooge.crm.usermanagement.domain.identity.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates Cognito reset completion with authoritative local session invalidation. */
@Service
public class PasswordResetCompletionService {
    private final IdentityProviderPort provider;
    private final ResetTransitionTransaction transitions;

    public PasswordResetCompletionService(IdentityProviderPort provider, ResetTransitionTransaction transitions) {
        this.provider = provider;
        this.transitions = transitions;
    }

    public void complete(String email, String code, String newPassword, CorrelationId correlationId) {
        ResetTransition transition = transitions.begin(email);
        CredentialOperationResult result = provider.confirmPasswordReset(transition.userId(), code, newPassword);
        switch (result.outcome()) {
            case SUCCEEDED -> provider.signOutEverywhere(transitions.complete(transition.id(), correlationId));
            case PASSWORD_POLICY_REJECTED -> {
                transitions.reject(transition.id());
                throw new PasswordPolicyException();
            }
            case RESET_CODE_INVALID, REJECTED -> {
                transitions.reject(transition.id());
                throw new ResetCodeInvalidException();
            }
            case TRANSIENT_FAILURE -> throw new IdentityProviderUnavailableException(result.code());
        }
    }

    @Service
    public static class ResetTransitionTransaction {
        private final CrmUserRepository users;
        private final SessionLifecycleService sessions;
        private final AuditAppendService audit;
        private final Clock clock;

        public ResetTransitionTransaction(CrmUserRepository users, SessionLifecycleService sessions,
                AuditAppendService audit, Clock clock) {
            this.users = users;
            this.sessions = sessions;
            this.audit = audit;
            this.clock = clock;
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public ResetTransition begin(String email) {
            CrmUser user = users.findByEmailNormalizedForUpdate(CrmUser.normalizeEmail(Objects.requireNonNull(email, "email")))
                    .filter(this::eligible).orElseThrow(ResetCodeInvalidException::new);
            UUID id = UUID.randomUUID();
            user.beginCredentialTransition(id, CredentialTransitionType.PASSWORD_RESET, clock.instant().truncatedTo(ChronoUnit.MICROS));
            return new ResetTransition(id, user.id());
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public UUID complete(UUID transitionId, CorrelationId correlationId) {
            CrmUser user = users.findByCredentialTransitionIdForUpdate(transitionId)
                    .orElseThrow(ResetCodeInvalidException::new);
            sessions.terminateAllForUser(user.id(), SessionTerminationReason.PASSWORD_RESET_COMPLETED);
            user.clearCredentialTransition(transitionId, clock.instant().truncatedTo(ChronoUnit.MICROS));
            audit.append(AuditIdempotencyKey.forRequest(AuditAction.PASSWORD_RESET_COMPLETED, transitionId.toString()),
                    AuditAction.PASSWORD_RESET_COMPLETED, AuditOutcome.SUCCEEDED, user.id(), user.id(), correlationId,
                    AuditPayload.empty());
            return user.id();
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void reject(UUID transitionId) {
            users.findByCredentialTransitionIdForUpdate(transitionId)
                    .ifPresent(user -> user.clearCredentialTransition(transitionId, clock.instant().truncatedTo(ChronoUnit.MICROS)));
        }

        private boolean eligible(CrmUser user) {
            return (user.status() == AccountStatus.ACTIVE || user.status() == AccountStatus.DISABLED)
                    && user.role() != Role.ROOT_ADMIN && user.credentialTransitionId() == null;
        }
    }

    private record ResetTransition(UUID id, UUID userId) {
    }
}
