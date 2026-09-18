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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/**
 * Disable, enable and delete change only the locked target the recheck returns, end its sessions,
 * enqueue its provider commands and audit it as one unit, and converge on replay.
 *
 * <p><b>The recheck, session lifecycle, command outbox and audit journal are Mockito mocks.</b>
 * Locking, transaction membership, dispatch and the stored rows are proven in
 * {@code UserLifecycleApiIT}.
 */
class UserLifecycleServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T02:00:00Z");
    private static final CorrelationId CORRELATION = new CorrelationId("correlation-1");
    private static final String KEY = "request-key-1";

    private final MutationAuthorizationService authorization = mock(MutationAuthorizationService.class);
    private final SessionLifecycleService sessions = mock(SessionLifecycleService.class);
    private final IdentityCommandService identityCommands = mock(IdentityCommandService.class);
    private final IdentityCommandOutboxRepository identityCommandOutbox = mock(IdentityCommandOutboxRepository.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final AuditOutboxRepository auditOutbox = mock(AuditOutboxRepository.class);
    private final UserLifecycleService lifecycle = new UserLifecycleService(
            authorization, sessions, identityCommands, identityCommandOutbox, audit, auditOutbox, Clock.fixed(NOW, ZoneOffset.UTC));

    private static CrmUser active(Role role) {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", role, NOW.minus(Duration.ofDays(1)));
        user.activate("sub-" + id, NOW.minus(Duration.ofHours(1)));
        return user;
    }

    private static CrmUser disabled(Role role) {
        CrmUser user = active(role);
        user.disable(NOW.minus(Duration.ofMinutes(30)));
        return user;
    }

    private static CrmUser pending(Role role) {
        UUID id = UUID.randomUUID();
        return CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", role, NOW.minus(Duration.ofDays(1)));
    }

    private static Actor signedIn(CrmUser user) {
        return new Actor(user.id(), user.role(), new SessionIdentity(user.cognitoSub(), "family-" + user.id(), NOW.minusSeconds(60)));
    }

    /** Each operation's commands are keyed on its own action, so one request key cannot merge two operations. */
    private static IdentityCommandKey commandKey(IdentityCommandType type, CrmUser target, AuditAction action) {
        return IdentityCommandKey.forRequest(type, target.id(), action.name() + ":" + KEY);
    }

    private void enqueueReturnsCommands() {
        when(identityCommands.enqueue(any(), any(), any())).thenAnswer(invocation -> IdentityCommandOutbox.pending(
                invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2), 1, NOW));
    }

    private static AuditOutbox earlierAudit(AuditAction action, UUID actorId, UUID targetId) {
        return AuditOutbox.pending(AuditEvent.of(UUID.randomUUID(), action, AuditOutcome.SUCCEEDED, actorId, targetId, NOW,
                CORRELATION, AuditPayload.empty()), AuditIdempotencyKey.forRequest(action, KEY), NOW);
    }

    private static AuditPayload statusChange(AccountStatus before, AccountStatus after, int terminatedSessions) {
        return AuditPayload.of(AuditChangeSet.of(
                new AuditChange(AuditField.ACCOUNT_STATUS, before.name(), after.name()),
                AuditChange.set(AuditField.TERMINATED_SESSION_COUNT, Integer.toString(terminatedSessions))));
    }

    @Test
    void aDisableEndsEverySessionEnqueuesSignOutBeforeTheProviderDisableAndAuditsTheChange() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        when(authorization.authorize(actor, UserOperation.DISABLE_USER, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));
        when(sessions.terminateAllForUser(agent.id(), SessionTerminationReason.ACCOUNT_DISABLED)).thenReturn(2);
        enqueueReturnsCommands();

        IdentityCommandOutbox result = lifecycle.disable(actor, agent.id(), KEY, CORRELATION);

        assertThat(agent.status()).isEqualTo(AccountStatus.DISABLED);
        assertThat(result.commandType()).isEqualTo(IdentityCommandType.DISABLE_USER);
        InOrder order = inOrder(sessions, identityCommands, audit);
        order.verify(sessions).terminateAllForUser(agent.id(), SessionTerminationReason.ACCOUNT_DISABLED);
        // Sign-out first, while the provider profile is still enabled: disabling revokes only access tokens.
        order.verify(identityCommands).enqueue(agent.id(), IdentityCommandType.GLOBAL_SIGN_OUT,
                commandKey(IdentityCommandType.GLOBAL_SIGN_OUT, agent, AuditAction.USER_DISABLED));
        order.verify(identityCommands).enqueue(agent.id(), IdentityCommandType.DISABLE_USER,
                commandKey(IdentityCommandType.DISABLE_USER, agent, AuditAction.USER_DISABLED));
        order.verify(audit).append(
                AuditIdempotencyKey.forRequest(AuditAction.USER_DISABLED, KEY),
                AuditAction.USER_DISABLED,
                AuditOutcome.SUCCEEDED,
                admin.id(),
                agent.id(),
                CORRELATION,
                statusChange(AccountStatus.ACTIVE, AccountStatus.DISABLED, 2));
    }

    @Test
    void onlyAnActiveUserCanBeDisabledAndARefusalRecordsNothing() {
        CrmUser admin = active(Role.ADMIN);
        for (CrmUser target : List.of(pending(Role.AGENT), disabled(Role.AGENT))) {
            AccountStatus before = target.status();
            when(authorization.authorize(any(), eq(UserOperation.DISABLE_USER), eq(target.id())))
                    .thenReturn(new AuthorizedTarget(admin, target));

            assertThatThrownBy(() -> lifecycle.disable(signedIn(admin), target.id(), KEY, CORRELATION))
                    .as(before.name())
                    .isInstanceOf(UserStatusConflictException.class);
            assertThat(target.status()).isEqualTo(before);
        }
        verifyNoInteractions(sessions, identityCommands, audit);
    }

    @Test
    void anEnableReactivatesTheSameDisabledUserEnqueuesTheProviderEnableAndEndsNoSession() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = disabled(Role.AGENT);
        Actor actor = signedIn(admin);
        when(authorization.authorize(actor, UserOperation.ENABLE_USER, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));
        enqueueReturnsCommands();

        IdentityCommandOutbox result = lifecycle.enable(actor, agent.id(), KEY, CORRELATION);

        assertThat(agent.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(result.commandType()).isEqualTo(IdentityCommandType.ENABLE_USER);
        verify(identityCommands).enqueue(agent.id(), IdentityCommandType.ENABLE_USER,
                commandKey(IdentityCommandType.ENABLE_USER, agent, AuditAction.USER_ENABLED));
        verifyNoMoreInteractions(identityCommands);
        // Nothing to end: disabling already terminated every session, and none may be revived.
        verifyNoInteractions(sessions);
        verify(audit).append(
                AuditIdempotencyKey.forRequest(AuditAction.USER_ENABLED, KEY),
                AuditAction.USER_ENABLED,
                AuditOutcome.SUCCEEDED,
                admin.id(),
                agent.id(),
                CORRELATION,
                AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.ACCOUNT_STATUS, "DISABLED", "ACTIVE"))));
    }

    @Test
    void onlyADisabledUserCanBeEnabled() {
        CrmUser admin = active(Role.ADMIN);
        for (CrmUser target : List.of(active(Role.AGENT), pending(Role.AGENT))) {
            AccountStatus before = target.status();
            when(authorization.authorize(any(), eq(UserOperation.ENABLE_USER), eq(target.id())))
                    .thenReturn(new AuthorizedTarget(admin, target));

            assertThatThrownBy(() -> lifecycle.enable(signedIn(admin), target.id(), KEY, CORRELATION))
                    .as(before.name())
                    .isInstanceOf(UserStatusConflictException.class);
            assertThat(target.status()).isEqualTo(before);
        }
        verifyNoInteractions(sessions, identityCommands, audit);
    }

    @Test
    void aDeletionIsTerminalEndsEverySessionEnqueuesSignOutBeforeTheProviderDisableAndAuditsIt() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        when(authorization.authorizeDeletion(actor, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));
        when(sessions.terminateAllForUser(agent.id(), SessionTerminationReason.ACCOUNT_DELETED)).thenReturn(1);
        enqueueReturnsCommands();

        IdentityCommandOutbox result = lifecycle.delete(actor, agent.id(), KEY, CORRELATION);

        assertThat(agent.status()).isEqualTo(AccountStatus.DELETED);
        assertThat(agent.deletedAt()).isEqualTo(NOW);
        assertThat(result.commandType()).isEqualTo(IdentityCommandType.DISABLE_USER);
        InOrder order = inOrder(sessions, identityCommands, audit);
        order.verify(sessions).terminateAllForUser(agent.id(), SessionTerminationReason.ACCOUNT_DELETED);
        order.verify(identityCommands).enqueue(agent.id(), IdentityCommandType.GLOBAL_SIGN_OUT,
                commandKey(IdentityCommandType.GLOBAL_SIGN_OUT, agent, AuditAction.USER_DELETED));
        // Disable, never delete: the provider profile is retained for its subject mapping and email reservation.
        order.verify(identityCommands).enqueue(agent.id(), IdentityCommandType.DISABLE_USER,
                commandKey(IdentityCommandType.DISABLE_USER, agent, AuditAction.USER_DELETED));
        order.verify(audit).append(
                AuditIdempotencyKey.forRequest(AuditAction.USER_DELETED, KEY),
                AuditAction.USER_DELETED,
                AuditOutcome.SUCCEEDED,
                admin.id(),
                agent.id(),
                CORRELATION,
                statusChange(AccountStatus.ACTIVE, AccountStatus.DELETED, 1));
    }

    @Test
    void aPendingOrDisabledUserCanAlsoBeDeleted() {
        CrmUser admin = active(Role.ADMIN);
        enqueueReturnsCommands();
        for (CrmUser target : List.of(pending(Role.AGENT), disabled(Role.AGENT))) {
            AccountStatus before = target.status();
            when(authorization.authorizeDeletion(any(), eq(target.id()))).thenReturn(new AuthorizedTarget(admin, target));

            lifecycle.delete(signedIn(admin), target.id(), KEY, CORRELATION);

            assertThat(target.status()).as(before.name()).isEqualTo(AccountStatus.DELETED);
            verify(audit).append(
                    AuditIdempotencyKey.forRequest(AuditAction.USER_DELETED, KEY),
                    AuditAction.USER_DELETED,
                    AuditOutcome.SUCCEEDED,
                    admin.id(),
                    target.id(),
                    CORRELATION,
                    statusChange(before, AccountStatus.DELETED, 0));
        }
    }

    @Test
    void aReplayedDisableReturnsTheOriginalCommandAndNeverDisablesAUserReEnabledSince() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser reEnabled = active(Role.AGENT);
        IdentityCommandKey key = commandKey(IdentityCommandType.DISABLE_USER, reEnabled, AuditAction.USER_DISABLED);
        IdentityCommandOutbox original = IdentityCommandOutbox.pending(reEnabled.id(), IdentityCommandType.DISABLE_USER, key, 2, NOW);
        when(authorization.authorize(any(), eq(UserOperation.DISABLE_USER), eq(reEnabled.id())))
                .thenReturn(new AuthorizedTarget(admin, reEnabled));
        when(auditOutbox.findByIdempotencyKey(AuditIdempotencyKey.forRequest(AuditAction.USER_DISABLED, KEY).value()))
                .thenReturn(Optional.of(earlierAudit(AuditAction.USER_DISABLED, admin.id(), reEnabled.id())));
        when(identityCommandOutbox.findByIdempotencyKey(key.value())).thenReturn(Optional.of(original));

        assertThat(lifecycle.disable(signedIn(admin), reEnabled.id(), KEY, CORRELATION)).isSameAs(original);

        assertThat(reEnabled.status()).isEqualTo(AccountStatus.ACTIVE);
        // Not re-appended: the terminated-session count of a replay would differ from the original's.
        verifyNoInteractions(sessions, identityCommands, audit);
    }

    @Test
    void replayingAKeyThatRecordedAnotherActorOrTargetConflictsAndChangesNothing() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        when(authorization.authorize(any(), eq(UserOperation.DISABLE_USER), eq(agent.id())))
                .thenReturn(new AuthorizedTarget(admin, agent));

        for (AuditOutbox earlier : List.of(
                earlierAudit(AuditAction.USER_DISABLED, UUID.randomUUID(), agent.id()),
                earlierAudit(AuditAction.USER_DISABLED, admin.id(), UUID.randomUUID()))) {
            when(auditOutbox.findByIdempotencyKey(AuditIdempotencyKey.forRequest(AuditAction.USER_DISABLED, KEY).value()))
                    .thenReturn(Optional.of(earlier));

            assertThatThrownBy(() -> lifecycle.disable(signedIn(admin), agent.id(), KEY, CORRELATION))
                    .isInstanceOf(AuditAppendConflictException.class);
        }
        assertThat(agent.status()).isEqualTo(AccountStatus.ACTIVE);
        verifyNoInteractions(sessions, identityCommands, audit);
    }

    @Test
    void aReplayedDeletionOfTheNowDeletedUserReturnsTheOriginalCommand() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        agent.softDelete(NOW);
        IdentityCommandKey key = commandKey(IdentityCommandType.DISABLE_USER, agent, AuditAction.USER_DELETED);
        IdentityCommandOutbox original = IdentityCommandOutbox.pending(agent.id(), IdentityCommandType.DISABLE_USER, key, 2, NOW);
        when(authorization.authorizeDeletion(any(), eq(agent.id()))).thenReturn(new AuthorizedTarget(admin, agent));
        when(auditOutbox.findByIdempotencyKey(AuditIdempotencyKey.forRequest(AuditAction.USER_DELETED, KEY).value()))
                .thenReturn(Optional.of(earlierAudit(AuditAction.USER_DELETED, admin.id(), agent.id())));
        when(identityCommandOutbox.findByIdempotencyKey(key.value())).thenReturn(Optional.of(original));

        assertThat(lifecycle.delete(signedIn(admin), agent.id(), KEY, CORRELATION)).isSameAs(original);

        verifyNoInteractions(sessions, identityCommands, audit);
    }

    @Test
    void aNewDeletionOfADeletedUserConflictsAndRecordsNothing() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        agent.softDelete(NOW);
        when(authorization.authorizeDeletion(any(), eq(agent.id()))).thenReturn(new AuthorizedTarget(admin, agent));

        assertThatThrownBy(() -> lifecycle.delete(signedIn(admin), agent.id(), KEY, CORRELATION))
                .isInstanceOf(UserDeletedException.class);

        verifyNoInteractions(sessions, identityCommands, audit);
    }

    @Test
    void aRefusedLifecycleActionLooksNothingUpAndRecordsNothing() {
        CrmUser admin = active(Role.ADMIN);
        UUID target = UUID.randomUUID();
        when(authorization.authorize(any(), any(), eq(target))).thenThrow(new OperationNotPermittedException(UserOperation.DISABLE_USER));
        when(authorization.authorizeDeletion(any(), eq(target))).thenThrow(new OperationNotPermittedException(UserOperation.DELETE_USER));

        assertThatThrownBy(() -> lifecycle.disable(signedIn(admin), target, KEY, CORRELATION)).isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> lifecycle.enable(signedIn(admin), target, KEY, CORRELATION)).isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> lifecycle.delete(signedIn(admin), target, KEY, CORRELATION)).isInstanceOf(OperationNotPermittedException.class);

        verifyNoInteractions(sessions, identityCommands, identityCommandOutbox, audit, auditOutbox);
    }
}
