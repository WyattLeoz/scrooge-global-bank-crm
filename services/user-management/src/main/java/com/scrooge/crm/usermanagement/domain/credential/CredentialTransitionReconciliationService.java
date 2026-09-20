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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/**
 * Private maintenance recovery for a password operation whose provider outcome is unknowable.
 *
 * <p>The marker stays in place: only a subsequent fresh authentication can prove a credential
 * transition safe to complete. Reconciliation therefore requests a new provider reset through the
 * durable outbox rather than guessing whether the earlier password call succeeded.
 */
@Service
public class CredentialTransitionReconciliationService {

    private final CrmUserRepository users;
    private final IdentityCommandService commands;
    private final AuditAppendService audit;
    private final Clock clock;
    private final Duration minimumAge;

    @Autowired
    public CredentialTransitionReconciliationService(CrmUserRepository users, IdentityCommandService commands,
            AuditAppendService audit, Clock clock, CredentialTransitionReconciliationProperties properties) {
        this(users, commands, audit, clock, properties.minimumAge());
    }

    CredentialTransitionReconciliationService(CrmUserRepository users, IdentityCommandService commands,
            AuditAppendService audit, Clock clock, Duration minimumAge) {
        this.users = Objects.requireNonNull(users, "users");
        this.commands = Objects.requireNonNull(commands, "commands");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (minimumAge == null || minimumAge.isNegative() || minimumAge.isZero()) {
            throw new IllegalArgumentException("minimumAge must be positive");
        }
        this.minimumAge = minimumAge;
    }

    /** Queues one idempotent reset request for an eligible stale transition. */
    @Transactional
    public IdentityCommandOutbox reconcile(UUID userId, CorrelationId correlationId) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(correlationId, "correlationId");
        CrmUser user = users.findAllByIdForUpdate(List.of(userId)).stream().findFirst()
                .orElseThrow(CredentialTransitionReconciliationRefusedException::new);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!eligible(user, now)) {
            throw new CredentialTransitionReconciliationRefusedException();
        }

        UUID transitionId = user.credentialTransitionId();
        String transitionKey = "credential-transition-reconciliation:" + transitionId;
        IdentityCommandOutbox command = commands.enqueue(user.id(), IdentityCommandType.RESET_PASSWORD,
                IdentityCommandKey.forRequest(IdentityCommandType.RESET_PASSWORD, user.id(), transitionKey));
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.CREDENTIAL_TRANSITION_RECONCILIATION_REQUESTED, transitionKey),
                AuditAction.CREDENTIAL_TRANSITION_RECONCILIATION_REQUESTED, AuditOutcome.SUCCEEDED, null, user.id(),
                correlationId, AuditPayload.empty());
        return command;
    }

    private boolean eligible(CrmUser user, Instant now) {
        if (user.status() == AccountStatus.DELETED || user.credentialTransitionId() == null
                || user.credentialTransitionStartedAt() == null) {
            return false;
        }
        if (user.credentialTransitionType() != CredentialTransitionType.PASSWORD_CHANGE
                && user.credentialTransitionType() != CredentialTransitionType.PASSWORD_RESET) {
            return false;
        }
        return !user.credentialTransitionStartedAt().plus(minimumAge).isAfter(now);
    }
}
