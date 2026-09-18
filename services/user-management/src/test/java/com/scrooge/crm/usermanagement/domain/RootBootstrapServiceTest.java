package com.scrooge.crm.usermanagement.domain;

import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapEmailPort;
import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapService;
import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.identity.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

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
        when(users.findByRole(Role.ROOT_ADMIN)).thenReturn(Optional.empty());
        when(email.rootEmail()).thenReturn("root@example.test");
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
    void returnsAnExistingRootWithoutReadingTheSecretOrWritingMoreWork() {
        CrmUser root = CrmUser.bootstrapRoot(java.util.UUID.randomUUID(), "Root", "Administrator", "root@example.test", Instant.EPOCH);
        when(users.findByRole(Role.ROOT_ADMIN)).thenReturn(Optional.of(root));

        assertThat(service.bootstrap()).isEqualTo(root.id());

        verify(users, never()).saveAndFlush(any());
        verifyNoInteractions(email, reservations, commands, audit);
    }

    @Test
    void rejectsBlankSecretBeforeAnyWrite() {
        when(users.findByRole(Role.ROOT_ADMIN)).thenReturn(Optional.empty());
        when(email.rootEmail()).thenReturn("  ");

        assertThatThrownBy(service::bootstrap).isInstanceOf(IllegalStateException.class);

        verify(users, never()).saveAndFlush(any());
        verifyNoInteractions(reservations, commands, audit);
    }
}
