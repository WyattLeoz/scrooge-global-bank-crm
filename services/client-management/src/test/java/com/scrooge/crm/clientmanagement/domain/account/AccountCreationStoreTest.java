package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountCreationStore;
import com.scrooge.crm.clientmanagement.domain.account.AccountException;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.account.AccountReservationCommitCommand;
import com.scrooge.crm.clientmanagement.domain.account.AccountReservationCommitCommandRepository;
import com.scrooge.crm.clientmanagement.domain.account.CreateAccountCommand;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountCreationStoreTest {

    private static final Instant NOW = Instant.parse("2026-10-08T08:00:00Z");

    private final AccountRepository accounts = mock(AccountRepository.class);
    private final AccountAuditOutboxRepository audits = mock(AccountAuditOutboxRepository.class);
    private final AccountNotificationOutboxRepository notifications = mock(AccountNotificationOutboxRepository.class);
    private final AccountReservationCommitCommandRepository reservationCommits =
        mock(AccountReservationCommitCommandRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final AccountCreationStore store =
        new AccountCreationStore(accounts, audits, notifications, reservationCommits, clock);

    private final UUID clientId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final Actor actor = new Actor("subject", "jti", NOW, "client", Set.of("accounts.write"), userId, "SG-TEST-ENTITY");

    @Test
    void persistWritesAccountAuditNotificationAndReservationCommitIntentTogether() {
        when(accounts.saveAndFlush(any(Account.class))).thenAnswer(invocation -> invocation.getArgument(0));
        UUID reservationId = UUID.randomUUID();

        Account saved = store.persist(command(), actor, "corr", "op-1", reservationId);

        assertThat(saved.accountId()).isNotNull();
        assertThat(saved.legalEntityId()).isEqualTo("SG-TEST-ENTITY");

        ArgumentCaptor<AccountAuditOutbox> audit = ArgumentCaptor.forClass(AccountAuditOutbox.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo("ACCOUNT_CREATED");
        assertThat(audit.getValue().operationId()).isEqualTo("op-1");
        assertThat(audit.getValue().accountId()).isEqualTo(saved.accountId());

        ArgumentCaptor<AccountNotificationOutbox> notification =
            ArgumentCaptor.forClass(AccountNotificationOutbox.class);
        verify(notifications).save(notification.capture());
        assertThat(notification.getValue().eventType()).isEqualTo(AccountNotificationEventType.ACCOUNT_CREATED);
        assertThat(notification.getValue().accountId()).isEqualTo(saved.accountId());

        ArgumentCaptor<AccountReservationCommitCommand> commit =
            ArgumentCaptor.forClass(AccountReservationCommitCommand.class);
        verify(reservationCommits).save(commit.capture());
        assertThat(commit.getValue().reservationId()).isEqualTo(reservationId);
    }

    @Test
    void findReplayReturnsTheActiveAccountForTheSameOperationAndActor() {
        Account existing = account();
        when(audits.findByOperationIdAndActionAndActorId("op-1", "ACCOUNT_CREATED", userId.toString()))
            .thenReturn(Optional.of(new AccountAuditOutbox(UUID.randomUUID(), "op-1", "corr", userId.toString(),
                clientId, existing.accountId(), "ACCOUNT_CREATED", "SUCCEEDED", NOW)));
        when(accounts.findById(existing.accountId())).thenReturn(Optional.of(existing));

        Optional<Account> replay = store.findReplay("op-1", userId, clientId);

        assertThat(replay).contains(existing);
    }

    @Test
    void findReplayRejectsIdempotencyKeyReusedForAnotherClient() {
        when(audits.findByOperationIdAndActionAndActorId("op-1", "ACCOUNT_CREATED", userId.toString()))
            .thenReturn(Optional.of(new AccountAuditOutbox(UUID.randomUUID(), "op-1", "corr", userId.toString(),
                UUID.randomUUID(), UUID.randomUUID(), "ACCOUNT_CREATED", "SUCCEEDED", NOW)));

        assertThatThrownBy(() -> store.findReplay("op-1", userId, clientId))
            .isInstanceOf(AccountException.class)
            .satisfies(ex -> assertThat(((AccountException) ex).code()).isEqualTo("idempotency-conflict"));
    }

    @Test
    void findReplayReturnsEmptyWhenNoCreationAuditExists() {
        when(audits.findByOperationIdAndActionAndActorId(any(), any(), any())).thenReturn(Optional.empty());

        assertThat(store.findReplay("op-1", userId, clientId)).isEmpty();

        verify(accounts, never()).findById(any());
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
