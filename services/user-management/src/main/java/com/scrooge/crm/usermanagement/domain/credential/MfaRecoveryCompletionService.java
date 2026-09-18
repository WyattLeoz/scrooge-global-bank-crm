package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.authorization.*;

import com.scrooge.crm.usermanagement.domain.session.*;

import com.scrooge.crm.usermanagement.domain.identity.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Settles a lost-TOTP recovery only after Cognito verifies a replacement software token. */
@Service
public class MfaRecoveryCompletionService {
    private final IdentityProviderPort provider;
    private final CrmUserRepository users;
    private final SessionLifecycleService sessions;
    private final AuditAppendService audit;
    private final Clock clock;

    public MfaRecoveryCompletionService(IdentityProviderPort provider, CrmUserRepository users,
            SessionLifecycleService sessions, AuditAppendService audit, Clock clock) {
        this.provider = provider;
        this.users = users;
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public void complete(SessionIdentity identity, CorrelationId correlationId) {
        CrmUser user = users.findByCognitoSubForUpdate(identity.subject())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));
        if (user.credentialTransitionId() == null
                || user.credentialTransitionType() != CredentialTransitionType.MFA_RECOVERY
                || user.credentialTransitionStartedAt() == null
                || !identity.authenticatedAt().truncatedTo(ChronoUnit.MICROS)
                        .isAfter(user.credentialTransitionStartedAt())) {
            throw new IllegalStateException("no MFA recovery eligible for completion");
        }
        IdentityProfile profile = provider.findUser(user.id())
                .filter(found -> identity.subject().equals(found.subject()) && found.totpActive())
                .orElseThrow(() -> new IdentityProviderUnavailableException("MFA_NOT_VERIFIED"));
        UUID transitionId = user.credentialTransitionId();
        sessions.terminateAllForUser(user.id(), SessionTerminationReason.MFA_RECOVERED);
        user.clearCredentialTransition(transitionId, clock.instant().truncatedTo(ChronoUnit.MICROS));
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.MFA_RECOVERY_COMPLETED, transitionId.toString()),
                AuditAction.MFA_RECOVERY_COMPLETED, AuditOutcome.SUCCEEDED, user.id(), user.id(), correlationId,
                AuditPayload.empty());
    }
}
