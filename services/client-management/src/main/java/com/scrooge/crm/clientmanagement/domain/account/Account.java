package com.scrooge.crm.clientmanagement.domain.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Client Management-owned bank-account record, ported from Account Management's
 * {@code bank_account} aggregate. Identifiers, lifecycle state, timestamps, optimistic-lock state,
 * and soft-deletion state are preserved so the Phase 6 account migration can copy rows verbatim.
 *
 * <p>
 * Accounts are never hard-deleted. {@link #delete(Instant)} sets a soft-deletion tombstone and an
 * existing tombstone is preserved on repeat calls (idempotent deletion).
 */
@Entity
@Table(name = "bank_account")
public class Account {

    @Id
    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Column(name = "account_type", nullable = false, length = 40)
    private String accountType;

    @Column(name = "account_status", nullable = false, length = 30)
    private String accountStatus;

    @Column(name = "opening_date", nullable = false)
    private LocalDate openingDate;

    @Column(name = "initial_deposit", nullable = false, precision = 19, scale = 4)
    private BigDecimal initialDeposit;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "branch_id", nullable = false, length = 40)
    private String branchId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    // Null until soft deletion; retained records are not automatically purged.
    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Version
    @Column(name = "record_version", nullable = false)
    private long recordVersion;

    protected Account() {
    }

    public Account(
        UUID accountId,
        UUID clientId,
        String legalEntityId,
        String accountType,
        String accountStatus,
        LocalDate openingDate,
        BigDecimal initialDeposit,
        String currency,
        String branchId,
        Instant createdAt
    ) {
        if (accountId == null || clientId == null) {
            throw new IllegalArgumentException("account and client identifiers are required");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legal entity ID is required");
        }
        if (createdAt == null) {
            throw new IllegalArgumentException("creation timestamp is required");
        }
        this.accountId = accountId;
        this.clientId = clientId;
        this.legalEntityId = legalEntityId;
        this.accountType = accountType;
        this.accountStatus = accountStatus;
        this.openingDate = openingDate;
        this.initialDeposit = initialDeposit;
        this.currency = currency;
        this.branchId = branchId;
        this.createdAt = createdAt;
    }

    /**
     * Rebuilds a persisted account verbatim, including its soft-deletion tombstone and optimistic
     * version. Used only by the one-shot account migrator to preserve identifier, timestamps,
     * lifecycle state, and version from the source snapshot without re-deriving them.
     */
    public static Account reconstruct(
        UUID accountId,
        UUID clientId,
        String legalEntityId,
        String accountType,
        String accountStatus,
        LocalDate openingDate,
        BigDecimal initialDeposit,
        String currency,
        String branchId,
        Instant createdAt,
        Instant deletedAt,
        long recordVersion
    ) {
        Account account = new Account(accountId, clientId, legalEntityId, accountType, accountStatus,
            openingDate, initialDeposit, currency, branchId, createdAt);
        account.deletedAt = deletedAt;
        account.recordVersion = recordVersion;
        return account;
    }

    /**
     * Soft-deletes the account. Idempotent: an existing tombstone is preserved.
     */
    public void delete(Instant at) {
        if (at == null) {
            throw new IllegalArgumentException("deletion timestamp is required");
        }
        if (deletedAt == null) {
            deletedAt = at;
        }
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public UUID accountId() {
        return accountId;
    }

    public UUID clientId() {
        return clientId;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public String accountType() {
        return accountType;
    }

    public String accountStatus() {
        return accountStatus;
    }

    public LocalDate openingDate() {
        return openingDate;
    }

    public BigDecimal initialDeposit() {
        return initialDeposit;
    }

    public String currency() {
        return currency;
    }

    public String branchId() {
        return branchId;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant deletedAt() {
        return deletedAt;
    }

    public long recordVersion() {
        return recordVersion;
    }
}
