package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;

import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;

import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProfile;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;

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
    private final IdentityCommandOutboxRepository commands;

    public MfaRecoveryCompletionService(IdentityProviderPort provider, CrmUserRepository users,
            SessionLifecycleService sessions, AuditAppendService audit, Clock clock, IdentityCommandOutboxRepository commands) {
        this.provider = provider;
        this.users = users;
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
        this.commands = commands;
    }

    /** Only discloses the validated token subject's own recovery state; grants no CRM access. */
    @Transactional(readOnly = true)
    public boolean isRequired(SessionIdentity identity) {
        return users.findByCognitoSub(identity.subject())
                .filter(user -> user.status() == AccountStatus.ACTIVE)
                .filter(user -> user.credentialTransitionId() != null
                        && user.credentialTransitionType() == CredentialTransitionType.MFA_RECOVERY)
                .isPresent();
    }

    @Transactional
    public void complete(SessionIdentity identity, CorrelationId correlationId) {
        CrmUser user = users.findByCognitoSubForUpdate(identity.subject())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));
        if (user.credentialTransitionId() == null
                || user.credentialTransitionType() != CredentialTransitionType.MFA_RECOVERY
                || user.credentialTransitionStartedAt() == null) {
            throw new ProblemException(Problem.MFA_RECOVERY_INCOMPLETE);
        }
        // Do not let completion overtake the asynchronous authenticator deletion. Otherwise a
        // delayed dispatcher could delete the replacement after we grant normal access again.
        commands.findFirstByUserIdAndCommandTypeOrderByUserSequenceDesc(user.id(), IdentityCommandType.RESET_MFA)
                .filter(command -> command.status() == IdentityCommandStatus.COMPLETED && command.lastError() == null)
                .orElseThrow(() -> new ProblemException(Problem.MFA_RECOVERY_RESET_PENDING));
        if (!identity.authenticatedAt().truncatedTo(ChronoUnit.MICROS).isAfter(user.credentialTransitionStartedAt())) {
            throw new ProblemException(Problem.MFA_RECOVERY_REAUTHENTICATION_REQUIRED);
        }
        IdentityProfile profile = provider.findUser(user.id())
                .filter(found -> identity.subject().equals(found.subject()) && !found.passwordChangeRequired())
                .orElseThrow(() -> new ProblemException(Problem.MFA_RECOVERY_AUTHENTICATOR_NOT_VERIFIED));
        if (!profile.totpActive()) {
            // As in onboarding, managed login may register and verify the replacement without
            // persisting its active preference. Activation must read Cognito back; accepting a
            // command alone is never proof that the replacement is available.
            profile = provider.activateRegisteredTotp(user.id())
                    .filter(found -> identity.subject().equals(found.subject()) && !found.passwordChangeRequired())
                    .orElseThrow(() -> new ProblemException(Problem.MFA_RECOVERY_AUTHENTICATOR_NOT_VERIFIED));
        }
        if (!profile.totpActive()) {
            throw new ProblemException(Problem.MFA_RECOVERY_AUTHENTICATOR_NOT_VERIFIED);
        }
        UUID transitionId = user.credentialTransitionId();
        sessions.terminateAllForUser(user, SessionTerminationReason.MFA_RECOVERED);
        user.clearCredentialTransition(transitionId, clock.instant().truncatedTo(ChronoUnit.MICROS));
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.MFA_RECOVERY_COMPLETED, transitionId.toString()),
                AuditAction.MFA_RECOVERY_COMPLETED, AuditOutcome.SUCCEEDED, user.id(), user.id(), correlationId,
                AuditPayload.empty());
    }
}
