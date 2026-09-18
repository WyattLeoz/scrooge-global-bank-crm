package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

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

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The account-status changes an administrator makes to another user: disable, re-enable and soft
 * deletion.
 *
 * <p>Each runs in its own transaction, rechecked by {@link MutationAuthorizationService} first, and
 * changes only the locked target it returns. The status change, the ending of every session, the
 * identity commands and the audit record commit together or not at all; the provider is reached only
 * afterwards, by the dispatcher. Aurora stays authoritative: a provider call that fails, or has not
 * happened yet, can never restore CRM access, because every protected request reads the status and
 * session rows written here.
 *
 * <p><b>Disable and delete</b> end every session and enqueue {@link IdentityCommandType#GLOBAL_SIGN_OUT}
 * before {@link IdentityCommandType#DISABLE_USER}. Sign-out goes first, while the provider profile is
 * still enabled: disabling revokes only access tokens, and sign-out also revokes refresh tokens. Deletion
 * disables the provider profile and never deletes it, so its subject mapping and the email reservation
 * survive.
 *
 * <p><b>Enable</b> ends nothing and revives nothing. The sessions disabling ended stay terminated, so the
 * user must sign in again - with password and TOTP - before any protected access.
 *
 * <p><b>Replay.</b> A repeated {@code Idempotency-Key} finds the first attempt's audit record and returns
 * its command without changing anything, so a disable replayed after a re-enable never disables again.
 * The record is compared rather than re-appended, because a replay would end a different number of
 * sessions; a key that recorded another actor or target is refused. Commands are keyed on the action as
 * well as the request key, so one request key cannot merge two different operations on one user.
 */
@Service
public class UserLifecycleService {

    private final MutationAuthorizationService authorization;
    private final SessionLifecycleService sessions;
    private final IdentityCommandService identityCommands;
    private final IdentityCommandOutboxRepository identityCommandOutbox;
    private final AuditAppendService audit;
    private final AuditOutboxRepository auditOutbox;
    private final Clock clock;

    public UserLifecycleService(
            MutationAuthorizationService authorization,
            SessionLifecycleService sessions,
            IdentityCommandService identityCommands,
            IdentityCommandOutboxRepository identityCommandOutbox,
            AuditAppendService audit,
            AuditOutboxRepository auditOutbox,
            Clock clock) {
        this.authorization = authorization;
        this.sessions = sessions;
        this.identityCommands = identityCommands;
        this.identityCommandOutbox = identityCommandOutbox;
        this.audit = audit;
        this.auditOutbox = auditOutbox;
        this.clock = clock;
    }

    /** Disables an active user and returns the command that disables them at the provider. */
    @Transactional
    public IdentityCommandOutbox disable(Actor actor, UUID targetUserId, String requestKey, CorrelationId correlationId) {
        AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.DISABLE_USER, targetUserId);
        Optional<IdentityCommandOutbox> replayed =
                replay(authorized, AuditAction.USER_DISABLED, IdentityCommandType.DISABLE_USER, requestKey);
        if (replayed.isPresent()) {
            return replayed.get();
        }
        CrmUser target = authorized.target();
        if (target.status() != AccountStatus.ACTIVE) {
            throw new UserStatusConflictException(target.id());
        }

        target.disable(now());
        int ended = sessions.terminateAllForUser(target.id(), SessionTerminationReason.ACCOUNT_DISABLED);
        IdentityCommandOutbox command = signOutAndDisable(target, AuditAction.USER_DISABLED, requestKey);
        append(authorized, AuditAction.USER_DISABLED, requestKey, correlationId,
                statusChange(AccountStatus.ACTIVE, AccountStatus.DISABLED, ended));
        return command;
    }

    /** Re-enables a disabled user under the same identity and returns the command that enables them at the provider. */
    @Transactional
    public IdentityCommandOutbox enable(Actor actor, UUID targetUserId, String requestKey, CorrelationId correlationId) {
        AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.ENABLE_USER, targetUserId);
        Optional<IdentityCommandOutbox> replayed =
                replay(authorized, AuditAction.USER_ENABLED, IdentityCommandType.ENABLE_USER, requestKey);
        if (replayed.isPresent()) {
            return replayed.get();
        }
        CrmUser target = authorized.target();
        if (target.status() != AccountStatus.DISABLED) {
            throw new UserStatusConflictException(target.id());
        }

        target.enable(now());
        IdentityCommandOutbox command = identityCommands.enqueue(target.id(), IdentityCommandType.ENABLE_USER,
                commandKey(IdentityCommandType.ENABLE_USER, target, AuditAction.USER_ENABLED, requestKey));
        append(authorized, AuditAction.USER_ENABLED, requestKey, correlationId, AuditPayload.of(AuditChangeSet.of(
                new AuditChange(AuditField.ACCOUNT_STATUS, AccountStatus.DISABLED.name(), AccountStatus.ACTIVE.name()))));
        return command;
    }

    /**
     * Soft-deletes a pending, active or disabled user, irreversibly, and returns the command that disables
     * them at the provider. A replay of the original deletion returns its command; any other request
     * against the deleted user is refused.
     */
    @Transactional
    public IdentityCommandOutbox delete(Actor actor, UUID targetUserId, String requestKey, CorrelationId correlationId) {
        AuthorizedTarget authorized = authorization.authorizeDeletion(actor, targetUserId);
        Optional<IdentityCommandOutbox> replayed =
                replay(authorized, AuditAction.USER_DELETED, IdentityCommandType.DISABLE_USER, requestKey);
        if (replayed.isPresent()) {
            return replayed.get();
        }
        CrmUser target = authorized.target();
        if (target.status().isTerminal()) {
            throw new UserDeletedException(target.id());
        }

        AccountStatus before = target.status();
        target.softDelete(now());
        int ended = sessions.terminateAllForUser(target.id(), SessionTerminationReason.ACCOUNT_DELETED);
        IdentityCommandOutbox command = signOutAndDisable(target, AuditAction.USER_DELETED, requestKey);
        append(authorized, AuditAction.USER_DELETED, requestKey, correlationId,
                statusChange(before, AccountStatus.DELETED, ended));
        return command;
    }

    /**
     * The first attempt's command, if this request key already completed this action.
     *
     * @throws AuditAppendConflictException if the key recorded a different actor or target
     */
    private Optional<IdentityCommandOutbox> replay(
            AuthorizedTarget authorized, AuditAction action, IdentityCommandType resultType, String requestKey) {
        Optional<AuditOutbox> earlier = auditOutbox.findByIdempotencyKey(AuditIdempotencyKey.forRequest(action, requestKey).value());
        if (earlier.isEmpty()) {
            return Optional.empty();
        }
        AuditOutbox recorded = earlier.get();
        if (!authorized.actor().id().equals(recorded.actorUserId()) || !authorized.target().id().equals(recorded.targetUserId())) {
            throw new AuditAppendConflictException(action, recorded.eventId());
        }
        return Optional.of(identityCommandOutbox
                .findByIdempotencyKey(commandKey(resultType, authorized.target(), action, requestKey).value())
                .orElseThrow(() -> new IllegalStateException("a lifecycle change was audited without its identity command: " + action)));
    }

    private IdentityCommandOutbox signOutAndDisable(CrmUser target, AuditAction action, String requestKey) {
        identityCommands.enqueue(target.id(), IdentityCommandType.GLOBAL_SIGN_OUT,
                commandKey(IdentityCommandType.GLOBAL_SIGN_OUT, target, action, requestKey));
        return identityCommands.enqueue(target.id(), IdentityCommandType.DISABLE_USER,
                commandKey(IdentityCommandType.DISABLE_USER, target, action, requestKey));
    }

    private void append(AuthorizedTarget authorized, AuditAction action, String requestKey, CorrelationId correlationId,
            AuditPayload payload) {
        audit.append(AuditIdempotencyKey.forRequest(action, requestKey), action, AuditOutcome.SUCCEEDED,
                authorized.actor().id(), authorized.target().id(), correlationId, payload);
    }

    private static IdentityCommandKey commandKey(IdentityCommandType type, CrmUser target, AuditAction action, String requestKey) {
        return IdentityCommandKey.forRequest(type, target.id(), action.name() + ":" + requestKey);
    }

    private static AuditPayload statusChange(AccountStatus before, AccountStatus after, int terminatedSessions) {
        return AuditPayload.of(AuditChangeSet.of(
                new AuditChange(AuditField.ACCOUNT_STATUS, before.name(), after.name()),
                AuditChange.set(AuditField.TERMINATED_SESSION_COUNT, Integer.toString(terminatedSessions))));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
