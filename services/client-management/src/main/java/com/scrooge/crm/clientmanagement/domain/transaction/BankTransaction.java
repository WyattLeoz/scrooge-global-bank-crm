package com.scrooge.crm.clientmanagement.domain.transaction;

import com.scrooge.crm.clientmanagement.domain.account.IsoCurrency;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable imported bank transaction. The CRM UUID {@code transactionId} is stable for the life of
 * the record; {@code (sourceSystem, bankTransactionId)} is the source identity and import
 * idempotency key. Source-owned fields (status, amount, currency, timestamps) may be updated by a
 * demonstrably newer source change, but the identity and client/account association never change.
 *
 * <p>
 * Every write flows through the {@link TransactionMoney} and {@link IsoCurrency} value objects, so
 * the stored primitive columns never hold an unvalidated value.
 */
@Entity
@Table(name = "bank_transaction")
public class BankTransaction {

    @Id
    @Column(name = "transaction_id", nullable = false, updatable = false)
    private UUID transactionId;

    @Column(name = "source_system", nullable = false, updatable = false, length = 64)
    private String sourceSystem;

    @Column(name = "bank_transaction_id", nullable = false, updatable = false, length = 200)
    private String bankTransactionId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 16)
    private TransactionType type;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private TransactionStatus status;

    @Column(name = "source_updated_at")
    private Instant sourceUpdatedAt;

    @Column(name = "imported_at", nullable = false)
    private Instant importedAt;

    protected BankTransaction() {
    }

    private BankTransaction(
        UUID transactionId,
        String sourceSystem,
        String bankTransactionId,
        UUID clientId,
        UUID accountId,
        String legalEntityId,
        TransactionType type,
        BigDecimal amount,
        String currency,
        Instant occurredAt,
        TransactionStatus status,
        Instant sourceUpdatedAt,
        Instant importedAt
    ) {
        this.transactionId = transactionId;
        this.sourceSystem = sourceSystem;
        this.bankTransactionId = bankTransactionId;
        this.clientId = clientId;
        this.accountId = accountId;
        this.legalEntityId = legalEntityId;
        this.type = type;
        this.amount = amount;
        this.currency = currency;
        this.occurredAt = occurredAt;
        this.status = status;
        this.sourceUpdatedAt = sourceUpdatedAt;
        this.importedAt = importedAt;
    }

    /**
     * A transaction already stored, as the transaction page cache gives it back. Never for a new
     * record: it keeps the given identifier and is not persisted.
     */
    public static BankTransaction restore(
        UUID transactionId,
        String sourceSystem,
        String bankTransactionId,
        UUID clientId,
        UUID accountId,
        String legalEntityId,
        TransactionType type,
        BigDecimal amount,
        String currency,
        Instant occurredAt,
        TransactionStatus status,
        Instant sourceUpdatedAt,
        Instant importedAt
    ) {
        Objects.requireNonNull(transactionId, "transaction ID is required");
        return new BankTransaction(transactionId, sourceSystem, bankTransactionId, clientId, accountId,
            legalEntityId, type, amount, currency, occurredAt, status, sourceUpdatedAt, importedAt);
    }

    /**
     * Creates a new transaction with a CRM-generated UUID from an already-validated source record.
     */
    public static BankTransaction create(SourceTransaction source, String legalEntityId, Instant importedAt) {
        return create(
            source.sourceSystem(),
            source.bankTransactionId(),
            source.clientId(),
            source.accountId(),
            legalEntityId,
            source.type(),
            source.amount(),
            source.currency(),
            source.occurredAt(),
            source.status(),
            source.sourceUpdatedAt(),
            importedAt
        );
    }

    /**
     * Creates a new transaction with a CRM-generated UUID. Validates the fixed-precision money and
     * required associations.
     */
    public static BankTransaction create(
        String sourceSystem,
        String bankTransactionId,
        UUID clientId,
        UUID accountId,
        String legalEntityId,
        TransactionType type,
        BigDecimal amount,
        String currency,
        Instant occurredAt,
        TransactionStatus status,
        Instant sourceUpdatedAt,
        Instant importedAt
    ) {
        requireText(sourceSystem, "source system");
        requireText(bankTransactionId, "bank transaction ID");
        Objects.requireNonNull(clientId, "client ID is required");
        Objects.requireNonNull(accountId, "account ID is required");
        requireText(legalEntityId, "legal entity ID");
        Objects.requireNonNull(type, "transaction type is required");
        Objects.requireNonNull(status, "transaction status is required");
        Objects.requireNonNull(occurredAt, "occurred-at instant is required");
        Objects.requireNonNull(importedAt, "imported-at instant is required");
        TransactionMoney.of(amount);
        String validatedCurrency = IsoCurrency.of(currency).code();
        return new BankTransaction(
            UUID.randomUUID(),
            sourceSystem,
            bankTransactionId,
            clientId,
            accountId,
            legalEntityId,
            type,
            amount,
            validatedCurrency,
            occurredAt,
            status,
            sourceUpdatedAt,
            importedAt
        );
    }

    /**
     * Applies a newer source-owned representation without changing the CRM identity or the
     * client/account association. Callers must first confirm the change is demonstrably newer via
     * {@link #isDemonstrablyNewer(Instant)}; the association is verified here and the database
     * trigger is the authoritative backstop.
     */
    public void applySourceUpdate(SourceTransaction source, Instant importedAt) {
        applySourceUpdate(
            source.clientId(),
            source.accountId(),
            source.type(),
            source.amount(),
            source.currency(),
            source.occurredAt(),
            source.status(),
            source.sourceUpdatedAt(),
            importedAt
        );
    }

    /**
     * Applies a newer source-owned representation without changing the CRM identity or the
     * client/account association.
     */
    public void applySourceUpdate(
        UUID sourceClientId,
        UUID sourceAccountId,
        TransactionType newType,
        BigDecimal newAmount,
        String newCurrency,
        Instant newOccurredAt,
        TransactionStatus newStatus,
        Instant newSourceUpdatedAt,
        Instant importedAt
    ) {
        if (!clientId.equals(sourceClientId) || !accountId.equals(sourceAccountId)) {
            throw new TransactionAssociationConflictException();
        }
        TransactionMoney.of(newAmount);
        this.type = newType;
        this.amount = newAmount;
        this.currency = IsoCurrency.of(newCurrency).code();
        this.occurredAt = newOccurredAt;
        this.status = newStatus;
        this.sourceUpdatedAt = newSourceUpdatedAt;
        this.importedAt = importedAt;
    }

    public boolean matchesSource(SourceTransaction source) {
        return matchesSource(
            source.clientId(),
            source.accountId(),
            source.type(),
            source.amount(),
            source.currency(),
            source.occurredAt(),
            source.status(),
            source.sourceUpdatedAt()
        );
    }

    public boolean matchesSource(
        UUID sourceClientId,
        UUID sourceAccountId,
        TransactionType otherType,
        BigDecimal otherAmount,
        String otherCurrency,
        Instant otherOccurredAt,
        TransactionStatus otherStatus,
        Instant otherSourceUpdatedAt
    ) {
        return clientId.equals(sourceClientId)
            && accountId.equals(sourceAccountId)
            && type == otherType
            && amount.compareTo(otherAmount) == 0
            && currency.equals(IsoCurrency.of(otherCurrency).code())
            && occurredAt.equals(otherOccurredAt)
            && status == otherStatus
            && Objects.equals(sourceUpdatedAt, otherSourceUpdatedAt);
    }

    /**
     * A stored representation may only be replaced when the incoming source change is
     * <em>demonstrably newer</em>:
     * <ul>
     *   <li>the stored record has no source timestamp and the candidate has one — newer;</li>
     *   <li>the candidate timestamp is strictly after the stored timestamp — newer;</li>
     *   <li>the candidate is absent, equal, or older — not newer (rejected as stale/contradictory),
     *       so a tie with different content cannot silently overwrite committed data.</li>
     * </ul>
     */
    public boolean isDemonstrablyNewer(Instant candidateSourceUpdatedAt) {
        if (candidateSourceUpdatedAt == null) {
            return false;
        }
        if (sourceUpdatedAt == null) {
            return true;
        }
        return candidateSourceUpdatedAt.isAfter(sourceUpdatedAt);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }

    public UUID transactionId() {
        return transactionId;
    }

    public String sourceSystem() {
        return sourceSystem;
    }

    public String bankTransactionId() {
        return bankTransactionId;
    }

    public UUID clientId() {
        return clientId;
    }

    public UUID accountId() {
        return accountId;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public TransactionType type() {
        return type;
    }

    public BigDecimal amount() {
        return amount;
    }

    public String currency() {
        return currency;
    }

    public Instant occurredAt() {
        return occurredAt;
    }

    public TransactionStatus status() {
        return status;
    }

    public Instant sourceUpdatedAt() {
        return sourceUpdatedAt;
    }

    public Instant importedAt() {
        return importedAt;
    }
}
