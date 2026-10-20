package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountCreationStore;
import com.scrooge.crm.clientmanagement.domain.account.AccountException;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.account.AccountService;
import com.scrooge.crm.clientmanagement.domain.account.CreateAccountCommand;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.account.ClientAccountCoordinationPort;
import com.scrooge.crm.clientmanagement.domain.client.ClientNotFoundException;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AccountServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-08T08:00:00Z");

    private final AccountRepository accounts = mock(AccountRepository.class);
    private final AccountAuditOutboxRepository audits = mock(AccountAuditOutboxRepository.class);
    private final AccountNotificationOutboxRepository notifications = mock(AccountNotificationOutboxRepository.class);
    private final AccountCreationStore creationStore = mock(AccountCreationStore.class);
    private final ClientAccountCoordinationPort clients = mock(ClientAccountCoordinationPort.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final AccountService service =
        new AccountService(accounts, audits, notifications, creationStore, clients, clock);

    private final UUID clientId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final Actor actor = new Actor("subject", "jti", NOW, "client", Set.of("accounts.write"), userId, "SG-TEST-ENTITY");

    @Test
    void creationUsesLocalEligibilityReservationAndDurablePersistence() {
        UUID reservationId = UUID.randomUUID();
        Account created = account();
        when(clients.checkEligibility(clientId, userId.toString(), "SG-TEST-ENTITY", "corr"))
            .thenReturn(new ClientAccountCoordinationPort.Eligibility(true, null));
        when(creationStore.findReplay("op", userId, clientId)).thenReturn(Optional.empty());
        when(clients.acquireReservation(clientId, userId.toString(), "SG-TEST-ENTITY", "op", "corr"))
            .thenReturn(new ClientAccountCoordinationPort.Reservation(reservationId, "ACQUIRED", NOW.plusSeconds(30)));
        when(creationStore.persist(command(), actor, "corr", "op", reservationId)).thenReturn(created);

        assertThat(service.create(command(), actor, "corr", "op")).isSameAs(created);

        verify(clients).checkEligibility(clientId, userId.toString(), "SG-TEST-ENTITY", "corr");
        verify(clients).acquireReservation(clientId, userId.toString(), "SG-TEST-ENTITY", "op", "corr");
        verify(creationStore).persist(command(), actor, "corr", "op", reservationId);
    }

    @Test
    void ineligibleClientCreatesNoReservationAndNoLocalState() {
        when(clients.checkEligibility(clientId, userId.toString(), "SG-TEST-ENTITY", "corr"))
            .thenReturn(new ClientAccountCoordinationPort.Eligibility(false, "CLIENT_INACTIVE"));

        assertThatThrownBy(() -> service.create(command(), actor, "corr", "op"))
            .isInstanceOf(AccountException.class)
            .satisfies(ex -> assertThat(((AccountException) ex).code()).isEqualTo("client-not-found"));

        verify(clients, never()).acquireReservation(any(), any(), any(), any(), any());
        verifyNoInteractions(creationStore);
    }

    @Test
    void replaySkipsReservationAcquisition() {
        Account existing = account();
        when(clients.checkEligibility(clientId, userId.toString(), "SG-TEST-ENTITY", "corr"))
            .thenReturn(new ClientAccountCoordinationPort.Eligibility(true, null));
        when(creationStore.findReplay("op", userId, clientId)).thenReturn(Optional.of(existing));

        assertThat(service.create(command(), actor, "corr", "op")).isSameAs(existing);

        verify(clients, never()).acquireReservation(any(), any(), any(), any(), any());
    }

    @Test
    void persistenceFailureReleasesReservationWithoutMaskingOriginalFailure() {
        UUID reservationId = UUID.randomUUID();
        RuntimeException failure = new IllegalStateException("database failed");
        when(clients.checkEligibility(clientId, userId.toString(), "SG-TEST-ENTITY", "corr"))
            .thenReturn(new ClientAccountCoordinationPort.Eligibility(true, null));
        when(creationStore.findReplay("op", userId, clientId)).thenReturn(Optional.empty());
        when(clients.acquireReservation(clientId, userId.toString(), "SG-TEST-ENTITY", "op", "corr"))
            .thenReturn(new ClientAccountCoordinationPort.Reservation(reservationId, "ACQUIRED", NOW.plusSeconds(30)));
        when(creationStore.persist(command(), actor, "corr", "op", reservationId)).thenThrow(failure);

        assertThatThrownBy(() -> service.create(command(), actor, "corr", "op")).isSameAs(failure);
        verify(clients).releaseReservation(reservationId, "ACCOUNT_CREATION_FAILED", "corr");
    }

    @Test
    void listAuthorizesLocallyAndWritesCollectionAuditWithNoAccountId() {
        when(accounts.findByLegalEntityIdAndClientIdAndDeletedAtIsNull(eq("SG-TEST-ENTITY"), eq(clientId), any())).thenReturn(Page.empty());

        service.list(clientId, PageRequest.of(0, 20), actor, "corr");

        verify(clients).authorizeRead(clientId, actor, "corr");
        ArgumentCaptor<AccountAuditOutbox> captured = ArgumentCaptor.forClass(AccountAuditOutbox.class);
        verify(audits).save(captured.capture());
        assertThat(captured.getValue().action()).isEqualTo("ACCOUNTS_LISTED");
        assertThat(captured.getValue().accountId()).isNull();
        assertThat(captured.getValue().outcome()).isEqualTo("SUCCEEDED");
        assertThat(captured.getValue().deliveryStatus()).isEqualTo(AccountAuditDeliveryStatus.PENDING);
    }

    @Test
    void softDeletionSetsTombstoneAndWritesAuditAndNotificationIntent() {
        Account account = account();
        when(accounts.findIncludingDeleted(account.accountId())).thenReturn(Optional.of(account));

        service.delete(account.accountId(), actor, "corr", "del-op");

        assertThat(account.deletedAt()).isEqualTo(NOW);

        ArgumentCaptor<AccountAuditOutbox> audit = ArgumentCaptor.forClass(AccountAuditOutbox.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo("ACCOUNT_DELETED");
        assertThat(audit.getValue().accountId()).isEqualTo(account.accountId());

        ArgumentCaptor<AccountNotificationOutbox> notification =
            ArgumentCaptor.forClass(AccountNotificationOutbox.class);
        verify(notifications).save(notification.capture());
        assertThat(notification.getValue().eventType()).isEqualTo(AccountNotificationEventType.ACCOUNT_DELETED);
        assertThat(notification.getValue().accountId()).isEqualTo(account.accountId());
    }

    @Test
    void deletionWithTransactionHistoryIsStillAllowedAsALocalStateTransition() {
        Account account = account();
        when(accounts.findIncludingDeleted(account.accountId())).thenReturn(Optional.of(account));

        // No TransactionReferencePort is consulted: an account with immutable transaction history is
        // soft-deleted, not vetoed, per the consolidation design.
        service.delete(account.accountId(), actor, "corr", "del-op");

        assertThat(account.deletedAt()).isEqualTo(NOW);
        verify(audits).save(any());
    }

    @Test
    void repeatedDeletionIsIdempotentAndWritesNoSecondIntent() {
        Account account = account();
        Instant firstDeletedAt = NOW.minusSeconds(3600);
        account.delete(firstDeletedAt);
        when(accounts.findIncludingDeleted(account.accountId())).thenReturn(Optional.of(account));

        service.delete(account.accountId(), actor, "corr", "del-op");

        assertThat(account.deletedAt()).isEqualTo(firstDeletedAt);
        verify(audits, never()).save(any());
        verify(notifications, never()).save(any());
    }

    @Test
    void clientAuthorizationFailureStopsBeforeAccountRead() {
        doThrow(new ClientNotFoundException()).when(clients)
            .authorizeRead(clientId, actor, "corr");

        assertThatThrownBy(() -> service.list(clientId, PageRequest.of(0, 20), actor, "corr"))
            .isInstanceOf(ClientNotFoundException.class);
        verify(accounts, never()).findByLegalEntityIdAndClientIdAndDeletedAtIsNull(any(), any(), any());
    }

    private Account account() {
        return new Account(UUID.randomUUID(), clientId, "SG-TEST-ENTITY", "Savings", "Active",
            LocalDate.parse("2026-09-12"), BigDecimal.ZERO, "SGD", "SG-01", NOW);
    }

    private CreateAccountCommand command() {
        return new CreateAccountCommand(clientId, "Savings", "Pending", LocalDate.parse("2026-09-12"),
            new BigDecimal("12.3400"), "SGD", "SG-01");
    }
}
