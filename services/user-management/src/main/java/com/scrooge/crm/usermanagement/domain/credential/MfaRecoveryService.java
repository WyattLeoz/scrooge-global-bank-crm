package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;

import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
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
    private final IdentityCommandOutboxRepository outbox;

    public MfaRecoveryService(MutationAuthorizationService authorization, SessionLifecycleService sessions,
            IdentityCommandService commands, AuditAppendService audit, Clock clock, IdentityCommandOutboxRepository outbox) {
        this.authorization = authorization;
        this.sessions = sessions;
        this.commands = commands;
        this.audit = audit;
        this.clock = clock;
        this.outbox = outbox;
    }

    @Transactional
    public IdentityCommandOutbox start(Actor actor, UUID userId, boolean identityVerified,
            String idempotencyKey, CorrelationId correlationId) {
        if (!identityVerified) {
            throw new IllegalArgumentException("Identity verification must be confirmed");
        }
        AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.START_MFA_RECOVERY, userId);
        CrmUser target = authorized.target();
        if (target.status() != AccountStatus.ACTIVE && target.status() != AccountStatus.DISABLED) {
            throw new ProblemException(Problem.USER_STATUS_CONFLICT, userId);
        }
        IdentityCommandKey commandKey = IdentityCommandKey.forRequest(IdentityCommandType.RESET_MFA, userId, idempotencyKey);
        // Authorization holds the user lock: concurrent retries observe the first transaction's
        // command and never restart the transition, revoke sessions again or duplicate the audit.
        var existing = outbox.findByIdempotencyKey(commandKey.value());
        if (existing.isPresent()) {
            return existing.get();
        }
        if (target.credentialTransitionId() != null) {
            throw new ActorAuthorizationException(AuthorizationDecision.DenialReason.CREDENTIAL_TRANSITION_ACTIVE);
        }

        IdentityCommandOutbox command = commands.enqueue(userId, IdentityCommandType.RESET_MFA, commandKey);
        UUID transitionId = UUID.randomUUID();
        target.beginCredentialTransition(transitionId, CredentialTransitionType.MFA_RECOVERY,
                clock.instant().truncatedTo(ChronoUnit.MICROS));
        sessions.terminateAllForUser(target, SessionTerminationReason.MFA_RECOVERED);
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.MFA_RECOVERY_STARTED, idempotencyKey),
                AuditAction.MFA_RECOVERY_STARTED, AuditOutcome.SUCCEEDED, authorized.actor().id(), userId,
                correlationId, AuditPayload.of(AuditChangeSet.of(
                        AuditChange.set(AuditField.RECOVERY_REFERENCE, command.id().toString()),
                        AuditChange.set(AuditField.IDENTITY_VERIFIED, "true"))));
        return command;
    }
}
