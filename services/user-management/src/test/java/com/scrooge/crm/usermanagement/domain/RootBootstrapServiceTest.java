package com.scrooge.crm.usermanagement.domain;

import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapEmailPort;
import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapService;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

class RootBootstrapServiceTest {

    private final RootBootstrapEmailPort email = Mockito.mock(RootBootstrapEmailPort.class);
    private final CrmUserRepository users = Mockito.mock(CrmUserRepository.class);
    private final CrmEmailReservationRepository reservations = Mockito.mock(CrmEmailReservationRepository.class);
    private final IdentityCommandService commands = Mockito.mock(IdentityCommandService.class);
    private final AuditAppendService audit = Mockito.mock(AuditAppendService.class);
    private final RootBootstrapService service = new RootBootstrapService(
            email, users, reservations, commands, audit,
            Clock.fixed(Instant.parse("2026-09-17T00:00:00Z"), ZoneOffset.UTC));

    @Test
    void createsTheRootThroughTheDedicatedFactoryAndRecordsItsDurableWork() {
        when(email.rootEmails()).thenReturn(List.of("root@example.test"));
        when(users.findByEmailNormalized("root@example.test")).thenReturn(Optional.empty());
        when(reservations.findByEmailNormalizedForUpdate("root@example.test")).thenReturn(Optional.empty());
        when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.bootstrap();

        ArgumentCaptor<CrmUser> saved = ArgumentCaptor.forClass(CrmUser.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().role()).isEqualTo(Role.ROOT_ADMIN);
        verify(reservations).saveAndFlush(any(CrmEmailReservation.class));
        verify(commands).enqueue(saved.getValue().id(), IdentityCommandType.CREATE_USER,
                IdentityCommandKey.once(IdentityCommandType.CREATE_USER, saved.getValue().id()));
        verify(audit).append(any(), org.mockito.ArgumentMatchers.eq(AuditAction.USER_CREATED),
                org.mockito.ArgumentMatchers.eq(AuditOutcome.SUCCEEDED), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq(saved.getValue().id()), any(), any());
    }

    @Test
    void createsEveryConfiguredRoot() {
        when(email.rootEmails()).thenReturn(List.of("a@example.test", "b@example.test"));
        when(users.findByEmailNormalized(any())).thenReturn(Optional.empty());
        when(reservations.findByEmailNormalizedForUpdate(any())).thenReturn(Optional.empty());
        when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service.bootstrap()).hasSize(2);

        ArgumentCaptor<CrmUser> saved = ArgumentCaptor.forClass(CrmUser.class);
        verify(users, Mockito.times(2)).saveAndFlush(saved.capture());
        assertThat(saved.getAllValues()).extracting(CrmUser::role).containsOnly(Role.ROOT_ADMIN);
        assertThat(saved.getAllValues()).extracting(CrmUser::email).containsExactly("a@example.test", "b@example.test");
    }

    @Test
    void anExistingRootIsKeptAndOnlyTheNewEmailIsCreated() {
        CrmUser root = CrmUser.bootstrapRoot(java.util.UUID.randomUUID(), "Root", "Administrator", "root@example.test", Instant.EPOCH);
        when(email.rootEmails()).thenReturn(List.of("root@example.test", "new@example.test"));
        when(users.findByEmailNormalized("root@example.test")).thenReturn(Optional.of(root));
        when(users.findByEmailNormalized("new@example.test")).thenReturn(Optional.empty());
        when(reservations.findByEmailNormalizedForUpdate("new@example.test")).thenReturn(Optional.empty());
        when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        List<java.util.UUID> roots = service.bootstrap();

        assertThat(roots).hasSize(2).contains(root.id());
        verify(users, Mockito.times(1)).saveAndFlush(any());
    }

    @Test
    void reRunningWithOnlyExistingRootsWritesNothing() {
        CrmUser root = CrmUser.bootstrapRoot(java.util.UUID.randomUUID(), "Root", "Administrator", "root@example.test", Instant.EPOCH);
        when(email.rootEmails()).thenReturn(List.of("root@example.test"));
        when(users.findByEmailNormalized("root@example.test")).thenReturn(Optional.of(root));

        assertThat(service.bootstrap()).containsExactly(root.id());

        verify(users, never()).saveAndFlush(any());
        verifyNoInteractions(reservations, commands, audit);
    }

    @Test
    void anEmailHeldByAnAgentIsNeverTurnedIntoARoot() {
        CrmUser agent = CrmUser.invite(java.util.UUID.randomUUID(), "Ada", "Lovelace", "agent@example.test", Role.AGENT, Instant.EPOCH);
        when(email.rootEmails()).thenReturn(List.of("agent@example.test"));
        when(users.findByEmailNormalized("agent@example.test")).thenReturn(Optional.of(agent));

        assertThat(service.bootstrap()).isEmpty();

        verify(users, never()).saveAndFlush(any());
        assertThat(agent.role()).isEqualTo(Role.AGENT);
        verifyNoInteractions(reservations, commands, audit);
    }

    @Test
    void rejectsBlankSecretBeforeAnyWrite() {
        when(email.rootEmails()).thenReturn(List.of("  "));

        assertThatThrownBy(service::bootstrap).isInstanceOf(IllegalStateException.class);

        verify(users, never()).saveAndFlush(any());
        verifyNoInteractions(reservations, commands, audit);
    }
}
