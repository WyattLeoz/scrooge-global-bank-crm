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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MfaRecoveryServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-16T06:00:00Z");
    private static final CorrelationId CORRELATION = new CorrelationId("recovery-correlation");
    private static final String KEY = "recovery-key";
    private final MutationAuthorizationService authorization = mock(MutationAuthorizationService.class);
    private final SessionLifecycleService sessions = mock(SessionLifecycleService.class);
    private final IdentityCommandService commands = mock(IdentityCommandService.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final IdentityCommandOutboxRepository outbox = mock(IdentityCommandOutboxRepository.class);
    private final MfaRecoveryService service = new MfaRecoveryService(authorization, sessions, commands, audit,
            Clock.fixed(NOW, ZoneOffset.UTC), outbox);

    private static CrmUser user(Role role, AccountStatus status) {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", id + "@example.test", role, NOW.minusSeconds(3600));
        user.activate("sub-" + id, NOW.minusSeconds(1800));
        if (status == AccountStatus.DISABLED) {
            user.disable(NOW.minusSeconds(60));
        }
        return user;
    }

    private static Actor actor(CrmUser user) {
        return new Actor(user.id(), user.role(), new SessionIdentity(user.cognitoSub(), "family-" + user.id(), NOW.minusSeconds(30)));
    }

    @Test
    void recoveryMarksTheTargetTerminatesSessionsAuditsAndEnqueuesTheProviderCommand() {
        CrmUser admin = user(Role.ADMIN, AccountStatus.ACTIVE);
        CrmUser target = user(Role.AGENT, AccountStatus.ACTIVE);
        Actor actor = actor(admin);
        IdentityCommandKey commandKey = IdentityCommandKey.forRequest(IdentityCommandType.RESET_MFA, target.id(), KEY);
        IdentityCommandOutbox command = IdentityCommandOutbox.pending(target.id(), IdentityCommandType.RESET_MFA, commandKey, 1, NOW);
        when(authorization.authorize(actor, UserOperation.START_MFA_RECOVERY, target.id()))
                .thenReturn(new AuthorizedTarget(admin, target));
        when(commands.enqueue(target.id(), IdentityCommandType.RESET_MFA, commandKey)).thenReturn(command);

        assertThat(service.start(actor, target.id(), true, KEY, CORRELATION)).isSameAs(command);

        assertThat(target.credentialTransitionType()).isEqualTo(CredentialTransitionType.MFA_RECOVERY);
        assertThat(target.credentialTransitionStartedAt()).isEqualTo(NOW);
        verify(sessions).terminateAllForUser(target, SessionTerminationReason.MFA_RECOVERED);
        verify(audit).append(AuditIdempotencyKey.forRequest(AuditAction.MFA_RECOVERY_STARTED, KEY),
                AuditAction.MFA_RECOVERY_STARTED, AuditOutcome.SUCCEEDED, admin.id(), target.id(), CORRELATION,
                AuditPayload.of(AuditChangeSet.of(AuditChange.set(AuditField.RECOVERY_REFERENCE, command.id().toString()),
                        AuditChange.set(AuditField.IDENTITY_VERIFIED, "true"))));
    }

    @Test
    void recoveryPreservesDisabledStatusAndRefusesAnExistingTransition() {
        CrmUser admin = user(Role.ADMIN, AccountStatus.ACTIVE);
        CrmUser disabled = user(Role.AGENT, AccountStatus.DISABLED);
        Actor actor = actor(admin);
        when(authorization.authorize(actor, UserOperation.START_MFA_RECOVERY, disabled.id()))
                .thenReturn(new AuthorizedTarget(admin, disabled));
        when(commands.enqueue(any(), any(), any())).thenReturn(IdentityCommandOutbox.pending(disabled.id(),
                IdentityCommandType.RESET_MFA, IdentityCommandKey.forRequest(IdentityCommandType.RESET_MFA, disabled.id(), KEY), 1, NOW));

        service.start(actor, disabled.id(), true, KEY, CORRELATION);
        assertThat(disabled.status()).isEqualTo(AccountStatus.DISABLED);

        CrmUser busy = user(Role.AGENT, AccountStatus.ACTIVE);
        busy.beginCredentialTransition(UUID.randomUUID(), CredentialTransitionType.PASSWORD_CHANGE, NOW.minusSeconds(1));
        when(authorization.authorize(actor, UserOperation.START_MFA_RECOVERY, busy.id()))
                .thenReturn(new AuthorizedTarget(admin, busy));
        assertThatThrownBy(() -> service.start(actor, busy.id(), true, KEY, CORRELATION))
                .isInstanceOf(ActorAuthorizationException.class);
        verify(sessions, never()).terminateAllForUser(eq(busy), any());
    }
    @Test
    void recoveryRequiresIdentityVerificationBeforeAnySideEffect() {
        CrmUser admin = user(Role.ADMIN, AccountStatus.ACTIVE);
        CrmUser target = user(Role.AGENT, AccountStatus.ACTIVE);
        assertThatThrownBy(() -> service.start(actor(admin), target.id(), false, KEY, CORRELATION))
                .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(authorization, sessions, commands, audit, outbox);
    }

    @Test
    void retryReturnsTheExistingCommandWithoutRestartingRecovery() {
        CrmUser admin = user(Role.ADMIN, AccountStatus.ACTIVE);
        CrmUser target = user(Role.AGENT, AccountStatus.ACTIVE);
        Actor actor = actor(admin);
        IdentityCommandKey key = IdentityCommandKey.forRequest(IdentityCommandType.RESET_MFA, target.id(), KEY);
        IdentityCommandOutbox command = IdentityCommandOutbox.pending(target.id(), IdentityCommandType.RESET_MFA, key, 1, NOW);
        target.beginCredentialTransition(UUID.randomUUID(), CredentialTransitionType.MFA_RECOVERY, NOW.minusSeconds(1));
        when(authorization.authorize(actor, UserOperation.START_MFA_RECOVERY, target.id()))
                .thenReturn(new AuthorizedTarget(admin, target));
        when(outbox.findByIdempotencyKey(key.value())).thenReturn(java.util.Optional.of(command));
        assertThat(service.start(actor, target.id(), true, KEY, CORRELATION)).isSameAs(command);
        org.mockito.Mockito.verifyNoInteractions(sessions, commands, audit);
        assertThat(target.credentialTransitionStartedAt()).isEqualTo(NOW.minusSeconds(1));
    }

}
