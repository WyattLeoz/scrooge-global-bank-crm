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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class CredentialTransitionReconciliationServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-17T08:00:00Z");
    private final CrmUserRepository users = Mockito.mock(CrmUserRepository.class);
    private final IdentityCommandService commands = Mockito.mock(IdentityCommandService.class);
    private final AuditAppendService audit = Mockito.mock(AuditAppendService.class);
    private final CredentialTransitionReconciliationService service = new CredentialTransitionReconciliationService(
            users, commands, audit, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(15));

    @Test
    void aStalePasswordChangeQueuesOneResetAndAuditWithoutSettlingTheMarker() {
        CrmUser user = transitioned(CredentialTransitionType.PASSWORD_CHANGE, NOW.minus(Duration.ofMinutes(15)));
        UUID transitionId = user.credentialTransitionId();
        String key = "credential-transition-reconciliation:" + transitionId;
        IdentityCommandKey commandKey = IdentityCommandKey.forRequest(IdentityCommandType.RESET_PASSWORD, user.id(), key);
        IdentityCommandOutbox command = IdentityCommandOutbox.pending(user.id(), IdentityCommandType.RESET_PASSWORD,
                commandKey, 1, NOW);
        when(users.findAllByIdForUpdate(List.of(user.id()))).thenReturn(List.of(user));
        when(commands.enqueue(user.id(), IdentityCommandType.RESET_PASSWORD, commandKey)).thenReturn(command);

        assertThat(service.reconcile(user.id(), new CorrelationId("reconcile-1"))).isSameAs(command);

        assertThat(user.credentialTransitionId()).isEqualTo(transitionId);
        verify(audit).append(AuditIdempotencyKey.forRequest(AuditAction.CREDENTIAL_TRANSITION_RECONCILIATION_REQUESTED, key),
                AuditAction.CREDENTIAL_TRANSITION_RECONCILIATION_REQUESTED, AuditOutcome.SUCCEEDED, null, user.id(),
                new CorrelationId("reconcile-1"), AuditPayload.empty());
    }

    @Test
    void itRefusesARecentUnsupportedDeletedOrMissingTransitionWithoutEnqueueing() {
        CrmUser recent = transitioned(CredentialTransitionType.PASSWORD_RESET, NOW.minus(Duration.ofMinutes(14)));
        CrmUser mfa = transitioned(CredentialTransitionType.MFA_RECOVERY, NOW.minus(Duration.ofMinutes(16)));
        CrmUser deleted = transitioned(CredentialTransitionType.PASSWORD_CHANGE, NOW.minus(Duration.ofMinutes(16)));
        deleted.softDelete(NOW.minusSeconds(1));
        UUID missing = UUID.randomUUID();
        for (CrmUser user : List.of(recent, mfa, deleted)) {
            when(users.findAllByIdForUpdate(List.of(user.id()))).thenReturn(List.of(user));
            assertThatThrownBy(() -> service.reconcile(user.id(), new CorrelationId("reconcile-2")))
                    .isInstanceOf(CredentialTransitionReconciliationRefusedException.class);
        }
        when(users.findAllByIdForUpdate(List.of(missing))).thenReturn(List.of());
        assertThatThrownBy(() -> service.reconcile(missing, new CorrelationId("reconcile-2")))
                .isInstanceOf(CredentialTransitionReconciliationRefusedException.class);
        verify(commands, never()).enqueue(any(), any(), any());
    }

    private static CrmUser transitioned(CredentialTransitionType type, Instant startedAt) {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", id + "@example.test", Role.AGENT, NOW.minus(Duration.ofHours(2)));
        user.activate("sub-" + id, NOW.minus(Duration.ofHours(1)));
        user.beginCredentialTransition(UUID.randomUUID(), type, startedAt);
        return user;
    }
}
