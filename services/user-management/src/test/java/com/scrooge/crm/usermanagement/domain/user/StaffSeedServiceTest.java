package com.scrooge.crm.usermanagement.domain.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class StaffSeedServiceTest {

    private final StaffSeedPort staff = mock(StaffSeedPort.class);
    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final CrmEmailReservationRepository reservations = mock(CrmEmailReservationRepository.class);
    private final IdentityCommandService commands = mock(IdentityCommandService.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final StaffSeedService service = new StaffSeedService(staff, users, reservations, commands, audit,
            Clock.fixed(Instant.parse("2026-10-18T00:00:00Z"), ZoneOffset.UTC));

    private static NewUser agent(String email) {
        return new NewUser(new UserName("Test", "Agent"), email, Role.AGENT);
    }

    @Test
    void invitesEachConfiguredAccountTheWayAnInvitationDoes() {
        when(staff.staff()).thenReturn(List.of(agent("a+agent@example.test"),
                new NewUser(new UserName("Test", "Admin"), "a+admin@example.test", Role.ADMIN)));
        when(reservations.findByEmailNormalizedForUpdate(any())).thenReturn(Optional.empty());
        when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service.seed()).hasSize(2);

        ArgumentCaptor<CrmUser> saved = ArgumentCaptor.forClass(CrmUser.class);
        verify(users, times(2)).saveAndFlush(saved.capture());
        assertThat(saved.getAllValues()).extracting(CrmUser::role).containsExactly(Role.AGENT, Role.ADMIN);
        assertThat(saved.getAllValues()).extracting(CrmUser::status).containsOnly(AccountStatus.PENDING);
        CrmUser first = saved.getAllValues().get(0);
        verify(reservations, times(2)).saveAndFlush(any(CrmEmailReservation.class));
        verify(commands).enqueue(first.id(), IdentityCommandType.CREATE_USER,
                IdentityCommandKey.once(IdentityCommandType.CREATE_USER, first.id()));
        verify(audit, times(2)).append(any(), eq(AuditAction.USER_CREATED), eq(AuditOutcome.SUCCEEDED), isNull(), any(), any(), any());
    }

    @Test
    void existingAndReservedEmailsAreSkippedSoReRunsAreSafe() {
        when(staff.staff()).thenReturn(List.of(agent("taken@example.test"), agent("former@example.test")));
        when(users.existsByEmailNormalized("taken@example.test")).thenReturn(true);
        when(reservations.findByEmailNormalizedForUpdate("former@example.test"))
                .thenReturn(Optional.of(mock(CrmEmailReservation.class)));

        assertThat(service.seed()).isEmpty();

        verify(users, never()).saveAndFlush(any());
        verifyNoInteractions(commands, audit);
    }

    @Test
    void nothingConfiguredMeansNothingWritten() {
        when(staff.staff()).thenReturn(List.of());

        assertThat(service.seed()).isEmpty();

        verifyNoInteractions(users, reservations, commands, audit);
    }
}
