package com.scrooge.crm.clientmanagement.domain.transaction;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransactionRepository;
import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionImportOutcome;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionImportService;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TransactionImportServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-08T08:00:00Z");
    private static final Instant OCCURRED_AT = Instant.parse("2026-10-01T10:00:00Z");
    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";

    private final ClientRepository clients = mock(ClientRepository.class);
    private final AccountRepository accounts = mock(AccountRepository.class);
    private final BankTransactionRepository transactions = mock(BankTransactionRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final TransactionImportService service = new TransactionImportService(
        clients, accounts, transactions, new LegalEntityContext(ENTITY), clock);

    private final UUID clientId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    @BeforeEach
    void knownClientAndAccount() {
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client()));
        when(accounts.findIncludingDeleted(accountId)).thenReturn(Optional.of(account("SGD", null)));
        when(transactions.findBySourceSystemAndBankTransactionId(any(), any())).thenReturn(Optional.empty());
        when(transactions.saveAndFlush(any(BankTransaction.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void firstImportCreatesTransactionWithCrmUuid() {
        var outcome = service.apply(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("10.0000"), "SGD", TransactionStatus.PENDING, null));

        assertThat(outcome).isInstanceOf(TransactionImportOutcome.Accepted.class);
        assertThat(((TransactionImportOutcome.Accepted) outcome).created()).isTrue();
        verify(transactions).saveAndFlush(any(BankTransaction.class));
    }

    @Test
    void identicalReplayIsANoOp() {
        BankTransaction existing = BankTransaction.create(SOURCE, "BTX-1", clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", OCCURRED_AT, TransactionStatus.PENDING, null, NOW);
        when(transactions.findBySourceSystemAndBankTransactionId(SOURCE, "BTX-1")).thenReturn(Optional.of(existing));

        var outcome = service.apply(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("10.0000"), "SGD", TransactionStatus.PENDING, null));

        assertThat(outcome).isInstanceOf(TransactionImportOutcome.Replayed.class);
        verify(transactions, never()).saveAndFlush(any(BankTransaction.class));
    }

    @Test
    void newerSourceUpdateChangesSameTransactionWithoutChangingUuid() {
        Instant sourceUpdatedAt = OCCURRED_AT.plusSeconds(60);
        BankTransaction existing = BankTransaction.create(SOURCE, "BTX-1", clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", OCCURRED_AT, TransactionStatus.PENDING,
            OCCURRED_AT, NOW);
        UUID originalId = existing.transactionId();
        when(transactions.findBySourceSystemAndBankTransactionId(SOURCE, "BTX-1")).thenReturn(Optional.of(existing));

        var outcome = service.apply(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("10.0000"), "SGD",
            TransactionStatus.COMPLETED, sourceUpdatedAt));

        assertThat(outcome).isInstanceOf(TransactionImportOutcome.Accepted.class);
        assertThat(((TransactionImportOutcome.Accepted) outcome).created()).isFalse();
        assertThat(existing.transactionId()).isEqualTo(originalId);
        assertThat(existing.status()).isEqualTo(TransactionStatus.COMPLETED);
    }

    @Test
    void rejectsUnknownClientAndAccount() {
        when(clients.findByClientId(clientId)).thenReturn(Optional.empty());
        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("1.0000"), "SGD", TransactionStatus.PENDING, null),
            TransactionRejectionReason.UNKNOWN_CLIENT);

        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client()));
        when(accounts.findIncludingDeleted(accountId)).thenReturn(Optional.empty());
        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("1.0000"), "SGD", TransactionStatus.PENDING, null),
            TransactionRejectionReason.UNKNOWN_ACCOUNT);
    }

    @Test
    void rejectsMissingAccountIdentifierBeforeRepositoryAccess() {
        assertRejected(source(SOURCE, "BTX-1", clientId, null, ENTITY, new BigDecimal("1.0000"), "SGD",
            TransactionStatus.PENDING, null), TransactionRejectionReason.MISSING_REQUIRED_FIELD);

        verifyNoInteractions(clients, accounts, transactions);
    }

    @Test
    void rejectsTransactionsTaggedForAnotherLegalEntity() {
        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, "OTHER-ENTITY", new BigDecimal("1.0000"), "SGD", TransactionStatus.PENDING, null),
            TransactionRejectionReason.LEGAL_ENTITY_MISMATCH);
    }

    @Test
    void rejectsClientAccountMismatchAndCurrencyMismatch() {
        UUID otherClient = UUID.randomUUID();
        when(clients.findByClientId(otherClient)).thenReturn(Optional.of(clientFor(otherClient)));
        assertRejected(source(SOURCE, "BTX-1", otherClient, accountId, ENTITY, new BigDecimal("1.0000"), "SGD", TransactionStatus.PENDING, null),
            TransactionRejectionReason.CLIENT_ACCOUNT_MISMATCH);

        when(accounts.findIncludingDeleted(accountId)).thenReturn(Optional.of(account("USD", null)));
        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("1.0000"), "SGD", TransactionStatus.PENDING, null),
            TransactionRejectionReason.CURRENCY_MISMATCH);
    }

    @Test
    void rejectsInvalidMoneyAndCurrency() {
        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("0.0000"), "SGD", TransactionStatus.PENDING, null),
            TransactionRejectionReason.INVALID_MONEY);
        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("1.00001"), "SGD", TransactionStatus.PENDING, null),
            TransactionRejectionReason.INVALID_MONEY);
        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("1.0000"), "sgd", TransactionStatus.PENDING, null),
            TransactionRejectionReason.INVALID_CURRENCY);
    }

    @Test
    void softDeletedAccountBlocksNewTransactions() {
        when(accounts.findIncludingDeleted(accountId)).thenReturn(Optional.of(account("SGD", NOW)));

        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("1.0000"), "SGD", TransactionStatus.PENDING, null),
            TransactionRejectionReason.ACCOUNT_DELETED);
    }

    @Test
    void softDeletedAccountStillAcceptsCorrectionsToExistingSourceTransaction() {
        BankTransaction existing = BankTransaction.create(SOURCE, "BTX-1", clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", OCCURRED_AT, TransactionStatus.PENDING,
            OCCURRED_AT, NOW);
        when(transactions.findBySourceSystemAndBankTransactionId(SOURCE, "BTX-1")).thenReturn(Optional.of(existing));
        when(accounts.findIncludingDeleted(accountId)).thenReturn(Optional.of(account("SGD", NOW)));

        var outcome = service.apply(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("10.0000"), "SGD",
            TransactionStatus.COMPLETED, OCCURRED_AT.plusSeconds(60)));

        assertThat(outcome).isInstanceOf(TransactionImportOutcome.Accepted.class);
        assertThat(existing.status()).isEqualTo(TransactionStatus.COMPLETED);
    }

    @Test
    void associationChangeIsRejectedRatherThanMoved() {
        BankTransaction existing = BankTransaction.create(SOURCE, "BTX-1", clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", OCCURRED_AT, TransactionStatus.PENDING,
            OCCURRED_AT, NOW);
        when(transactions.findBySourceSystemAndBankTransactionId(SOURCE, "BTX-1")).thenReturn(Optional.of(existing));
        UUID otherAccount = UUID.randomUUID();
        when(accounts.findIncludingDeleted(otherAccount)).thenReturn(Optional.of(
            new Account(otherAccount, clientId, ENTITY, "Savings", "Active", LocalDate.parse("2026-09-12"),
                BigDecimal.ZERO, "SGD", "SG-01", NOW)));

        assertRejected(source(SOURCE, "BTX-1", clientId, otherAccount, ENTITY, new BigDecimal("10.0000"), "SGD", TransactionStatus.COMPLETED, OCCURRED_AT.plusSeconds(60)),
            TransactionRejectionReason.ASSOCIATION_CONFLICT);
    }

    @Test
    void staleSourceChangeIsRejected() {
        Instant newerSourceUpdatedAt = OCCURRED_AT.plusSeconds(120);
        BankTransaction existing = BankTransaction.create(SOURCE, "BTX-1", clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", OCCURRED_AT, TransactionStatus.PENDING,
            newerSourceUpdatedAt, NOW);
        when(transactions.findBySourceSystemAndBankTransactionId(SOURCE, "BTX-1")).thenReturn(Optional.of(existing));

        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("10.0000"), "SGD", TransactionStatus.COMPLETED, OCCURRED_AT.plusSeconds(60)),
            TransactionRejectionReason.STALE_SOURCE_CHANGE);
    }

    @Test
    void equalTimestampWithDifferentContentIsRejectedRatherThanOverwriting() {
        Instant sharedTimestamp = OCCURRED_AT.plusSeconds(60);
        BankTransaction existing = BankTransaction.create(SOURCE, "BTX-1", clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", OCCURRED_AT, TransactionStatus.PENDING,
            sharedTimestamp, NOW);
        when(transactions.findBySourceSystemAndBankTransactionId(SOURCE, "BTX-1")).thenReturn(Optional.of(existing));

        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("999.0000"), "SGD", TransactionStatus.COMPLETED, sharedTimestamp),
            TransactionRejectionReason.STALE_SOURCE_CHANGE);
        assertThat(existing.amount()).isEqualByComparingTo("10.0000");
    }

    @Test
    void missingTimestampFollowingTimestampedRecordIsRejectedRatherThanOverwriting() {
        BankTransaction existing = BankTransaction.create(SOURCE, "BTX-1", clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", OCCURRED_AT, TransactionStatus.PENDING,
            OCCURRED_AT.plusSeconds(60), NOW);
        when(transactions.findBySourceSystemAndBankTransactionId(SOURCE, "BTX-1")).thenReturn(Optional.of(existing));

        assertRejected(source(SOURCE, "BTX-1", clientId, accountId, ENTITY, new BigDecimal("999.0000"), "SGD", TransactionStatus.COMPLETED, null),
            TransactionRejectionReason.STALE_SOURCE_CHANGE);
    }

    private void assertRejected(SourceTransaction source, TransactionRejectionReason reason) {
        var outcome = service.apply(source);
        assertThat(outcome).isInstanceOf(TransactionImportOutcome.Rejected.class);
        assertThat(((TransactionImportOutcome.Rejected) outcome).reason()).isEqualTo(reason);
    }

    private SourceTransaction source(
        String sourceSystem,
        String bankTransactionId,
        UUID client,
        UUID account,
        String entity,
        BigDecimal amount,
        String currency,
        TransactionStatus status,
        Instant sourceUpdatedAt
    ) {
        return new SourceTransaction(sourceSystem, bankTransactionId, client, account, entity,
            TransactionType.DEPOSIT, amount, currency, OCCURRED_AT, status, sourceUpdatedAt);
    }

    private Client client() {
        return clientFor(clientId);
    }

    private Client clientFor(UUID id) {
        return Client.create(new ClientId(id), ENTITY, UUID.randomUUID().toString(), new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"), new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")), NOW);
    }

    private Account account(String currency, Instant deletedAt) {
        Account account = new Account(accountId, clientId, ENTITY, "Savings", "Active", LocalDate.parse("2026-09-12"),
            BigDecimal.ZERO, currency, "SG-01", NOW);
        if (deletedAt != null) {
            account.delete(deletedAt);
        }
        return account;
    }
}
