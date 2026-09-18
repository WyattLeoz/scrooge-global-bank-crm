package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.authorization.*;

import com.scrooge.crm.usermanagement.domain.session.*;

import com.scrooge.crm.usermanagement.domain.identity.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Starts staff-authorised lost-TOTP recovery without retaining MFA secrets or evidence. */
@Service
public class MfaRecoveryService {
    private final MutationAuthorizationService authorization;
    private final SessionLifecycleService sessions;
    private final IdentityCommandService commands;
    private final AuditAppendService audit;
    private final Clock clock;

    public MfaRecoveryService(MutationAuthorizationService authorization, SessionLifecycleService sessions,
            IdentityCommandService commands, AuditAppendService audit, Clock clock) {
        this.authorization = authorization;
        this.sessions = sessions;
        this.commands = commands;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public IdentityCommandOutbox start(Actor actor, UUID userId, String verificationReference,
            String idempotencyKey, CorrelationId correlationId) {
        Objects.requireNonNull(verificationReference, "verificationReference must not be null");
        AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.START_MFA_RECOVERY, userId);
        CrmUser target = authorized.target();
        if (target.status() != AccountStatus.ACTIVE && target.status() != AccountStatus.DISABLED) {
            throw new UserStatusConflictException(userId);
        }
        if (target.credentialTransitionId() != null) {
            throw new ActorAuthorizationException(AuthorizationDecision.DenialReason.CREDENTIAL_TRANSITION_ACTIVE);
        }

        UUID transitionId = UUID.randomUUID();
        target.beginCredentialTransition(transitionId, CredentialTransitionType.MFA_RECOVERY,
                clock.instant().truncatedTo(ChronoUnit.MICROS));
        sessions.terminateAllForUser(userId, SessionTerminationReason.MFA_RECOVERED);
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.MFA_RECOVERY_STARTED, idempotencyKey),
                AuditAction.MFA_RECOVERY_STARTED, AuditOutcome.SUCCEEDED, authorized.actor().id(), userId,
                correlationId, AuditPayload.of(AuditChangeSet.of(
                        AuditChange.set(AuditField.VERIFICATION_REFERENCE, verificationReference))));
        return commands.enqueue(userId, IdentityCommandType.RESET_MFA,
                IdentityCommandKey.forRequest(IdentityCommandType.RESET_MFA, userId, idempotencyKey));
    }
}
