package com.scrooge.crm.usermanagement.domain;

import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapEmailPort;
import com.scrooge.crm.usermanagement.domain.bootstrap.RootBootstrapService;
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
