package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.authorization.*;

import com.scrooge.crm.usermanagement.domain.session.*;

import com.scrooge.crm.usermanagement.domain.identity.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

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
    private final MfaRecoveryService service = new MfaRecoveryService(authorization, sessions, commands, audit,
            Clock.fixed(NOW, ZoneOffset.UTC));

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

        assertThat(service.start(actor, target.id(), "HD-1042", KEY, CORRELATION)).isSameAs(command);

        assertThat(target.credentialTransitionType()).isEqualTo(CredentialTransitionType.MFA_RECOVERY);
        assertThat(target.credentialTransitionStartedAt()).isEqualTo(NOW);
        verify(sessions).terminateAllForUser(target.id(), SessionTerminationReason.MFA_RECOVERED);
        verify(audit).append(AuditIdempotencyKey.forRequest(AuditAction.MFA_RECOVERY_STARTED, KEY),
                AuditAction.MFA_RECOVERY_STARTED, AuditOutcome.SUCCEEDED, admin.id(), target.id(), CORRELATION,
                AuditPayload.of(AuditChangeSet.of(AuditChange.set(AuditField.VERIFICATION_REFERENCE, "HD-1042"))));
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

        service.start(actor, disabled.id(), "HD-1043", KEY, CORRELATION);
        assertThat(disabled.status()).isEqualTo(AccountStatus.DISABLED);

        CrmUser busy = user(Role.AGENT, AccountStatus.ACTIVE);
        busy.beginCredentialTransition(UUID.randomUUID(), CredentialTransitionType.PASSWORD_CHANGE, NOW.minusSeconds(1));
        when(authorization.authorize(actor, UserOperation.START_MFA_RECOVERY, busy.id()))
                .thenReturn(new AuthorizedTarget(admin, busy));
        assertThatThrownBy(() -> service.start(actor, busy.id(), "HD-1044", KEY, CORRELATION))
                .isInstanceOf(ActorAuthorizationException.class);
        verify(sessions, never()).terminateAllForUser(eq(busy.id()), any());
    }
}
