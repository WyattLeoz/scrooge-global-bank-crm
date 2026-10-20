package com.scrooge.crm.clientmanagement.domain.transaction;

import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionAssociationConflictException;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BankTransactionTest {

    private static final Instant OCCURRED_AT = Instant.parse("2026-10-01T10:00:00Z");
    private static final Instant IMPORTED_AT = Instant.parse("2026-10-08T00:00:00Z");
    private static final String ENTITY = "SG-TEST-ENTITY";

    @Test
    void createAssignsCrmUuidAndPreservesSourceIdentity() {
        UUID clientId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();

        BankTransaction transaction = create(clientId, accountId, new BigDecimal("10.0000"), "SGD", TransactionStatus.PENDING);

        assertThat(transaction.transactionId()).isNotNull();
        assertThat(transaction.sourceSystem()).isEqualTo("CORE-BANK");
        assertThat(transaction.bankTransactionId()).isEqualTo("BTX-1");
        assertThat(transaction.clientId()).isEqualTo(clientId);
        assertThat(transaction.accountId()).isEqualTo(accountId);
        assertThat(transaction.importedAt()).isEqualTo(IMPORTED_AT);
    }

    @Test
    void createFromSourceRecordPreservesIdentity() {
        UUID clientId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        SourceTransaction source = source(clientId, accountId, new BigDecimal("10.0000"), "SGD",
            TransactionStatus.PENDING, null);

        BankTransaction transaction = BankTransaction.create(source, ENTITY, IMPORTED_AT);

        assertThat(transaction.transactionId()).isNotNull();
        assertThat(transaction.bankTransactionId()).isEqualTo("BTX-1");
        assertThat(transaction.legalEntityId()).isEqualTo(ENTITY);
    }

    @Test
    void createRejectsInvalidMoneyAndCurrency() {
        UUID clientId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        assertThatThrownBy(() -> create(clientId, accountId, BigDecimal.ZERO, "SGD", TransactionStatus.PENDING))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> create(clientId, accountId, new BigDecimal("1.0000"), "sgd", TransactionStatus.PENDING))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void createRejectsMissingRequiredAssociations() {
        UUID clientId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        assertThatThrownBy(() -> BankTransaction.create("CORE-BANK", "BTX-1", null, accountId, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("1.0000"), "SGD", OCCURRED_AT, TransactionStatus.PENDING, null, IMPORTED_AT))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> BankTransaction.create("CORE-BANK", "BTX-1", clientId, accountId, " ",
            TransactionType.DEPOSIT, new BigDecimal("1.0000"), "SGD", OCCURRED_AT, TransactionStatus.PENDING, null, IMPORTED_AT))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sourceUpdateKeepsCrmUuidAndRejectsAssociationChange() {
        UUID clientId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        BankTransaction transaction = create(clientId, accountId, new BigDecimal("10.0000"), "SGD", TransactionStatus.PENDING);
        UUID originalId = transaction.transactionId();

        transaction.applySourceUpdate(
            clientId, accountId, TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD",
            OCCURRED_AT, TransactionStatus.COMPLETED, OCCURRED_AT.plusSeconds(3600), IMPORTED_AT.plusSeconds(1)
        );

        assertThat(transaction.transactionId()).isEqualTo(originalId);
        assertThat(transaction.status()).isEqualTo(TransactionStatus.COMPLETED);

        assertThatThrownBy(() -> transaction.applySourceUpdate(
            UUID.randomUUID(), accountId, TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD",
            OCCURRED_AT, TransactionStatus.COMPLETED, null, IMPORTED_AT.plusSeconds(2)))
            .isInstanceOf(TransactionAssociationConflictException.class);
    }

    @Test
    void matchesSourceDistinguishesIdenticalReplayFromNewerChange() {
        UUID clientId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        BankTransaction transaction = create(clientId, accountId, new BigDecimal("10.0000"), "SGD", TransactionStatus.PENDING);

        assertThat(transaction.matchesSource(source(clientId, accountId, new BigDecimal("10.0000"), "SGD",
            TransactionStatus.PENDING, null))).isTrue();
        assertThat(transaction.matchesSource(source(clientId, accountId, new BigDecimal("10.0000"), "SGD",
            TransactionStatus.COMPLETED, null))).isFalse();
    }

    @Test
    void demonstrablyNewerRequiresStrictlyLargerTimestampOrNullStoredTimestamp() {
        BankTransaction withTimestamp = createWithSourceUpdate(Instant.parse("2026-10-05T00:00:00Z"));

        assertThat(withTimestamp.isDemonstrablyNewer(Instant.parse("2026-10-06T00:00:00Z"))).isTrue();
        assertThat(withTimestamp.isDemonstrablyNewer(Instant.parse("2026-10-05T00:00:00Z"))).isFalse();
        assertThat(withTimestamp.isDemonstrablyNewer(Instant.parse("2026-10-04T00:00:00Z"))).isFalse();
        assertThat(withTimestamp.isDemonstrablyNewer(null)).isFalse();

        BankTransaction withoutTimestamp = create(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("1.0000"), "SGD", TransactionStatus.PENDING);
        assertThat(withoutTimestamp.isDemonstrablyNewer(Instant.parse("2026-10-06T00:00:00Z"))).isTrue();
        assertThat(withoutTimestamp.isDemonstrablyNewer(null)).isFalse();
    }

    private BankTransaction create(UUID clientId, UUID accountId, BigDecimal amount, String currency, TransactionStatus status) {
        return BankTransaction.create("CORE-BANK", "BTX-1", clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, amount, currency, OCCURRED_AT, status, null, IMPORTED_AT);
    }

    private BankTransaction createWithSourceUpdate(Instant sourceUpdatedAt) {
        return BankTransaction.create("CORE-BANK", "BTX-1", UUID.randomUUID(), UUID.randomUUID(), ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", OCCURRED_AT, TransactionStatus.PENDING,
            sourceUpdatedAt, IMPORTED_AT);
    }

    private SourceTransaction source(
        UUID clientId,
        UUID accountId,
        BigDecimal amount,
        String currency,
        TransactionStatus status,
        Instant sourceUpdatedAt
    ) {
        return new SourceTransaction("CORE-BANK", "BTX-1", clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, amount, currency, OCCURRED_AT, status, sourceUpdatedAt);
    }
}
