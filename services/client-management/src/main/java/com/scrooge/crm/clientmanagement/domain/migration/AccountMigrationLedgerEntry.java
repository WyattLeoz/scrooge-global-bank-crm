package com.scrooge.crm.clientmanagement.domain.migration;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Identifier-preserving account migration evidence: one row per migrated source account with a
 * content digest, so reruns are idempotent and a conflicting source row fails visibly instead of
 * overwriting the target.
 */
@Entity
@Table(name = "account_migration_ledger")
public class AccountMigrationLedgerEntry {

    @Id
    @Column(name = "ledger_id", nullable = false, updatable = false)
    private UUID ledgerId;

    @Column(name = "source_system", nullable = false, updatable = false, length = 64)
    private String sourceSystem;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Column(name = "source_account_id", nullable = false, updatable = false)
    private UUID sourceAccountId;

    @Column(name = "target_account_id", nullable = false, updatable = false)
    private UUID targetAccountId;

    @Column(name = "content_digest", nullable = false, updatable = false, length = 64)
    private String contentDigest;

    @Column(name = "migrated_at", nullable = false, updatable = false)
    private Instant migratedAt;

    protected AccountMigrationLedgerEntry() {
    }

    public AccountMigrationLedgerEntry(
        String sourceSystem,
        String legalEntityId,
        UUID sourceAccountId,
        UUID targetAccountId,
        String contentDigest,
        Instant migratedAt
    ) {
        if (sourceSystem == null || sourceSystem.isBlank()) {
            throw new IllegalArgumentException("source system is required");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legal entity ID is required");
        }
        if (sourceAccountId == null || targetAccountId == null) {
            throw new IllegalArgumentException("source and target account IDs are required");
        }
        if (contentDigest == null || !contentDigest.matches("^[0-9a-f]{64}$")) {
            throw new IllegalArgumentException("content digest must be lowercase SHA-256 hex");
        }
        if (migratedAt == null) {
            throw new IllegalArgumentException("migration instant is required");
        }
        this.ledgerId = UUID.randomUUID();
        this.sourceSystem = sourceSystem;
        this.legalEntityId = legalEntityId;
        this.sourceAccountId = sourceAccountId;
        this.targetAccountId = targetAccountId;
        this.contentDigest = contentDigest;
        this.migratedAt = migratedAt;
    }

    /** Rebuilds a persisted ledger entry verbatim, preserving its identifier. */
    public static AccountMigrationLedgerEntry reconstruct(
        UUID ledgerId,
        String sourceSystem,
        String legalEntityId,
        UUID sourceAccountId,
        UUID targetAccountId,
        String contentDigest,
        Instant migratedAt
    ) {
        AccountMigrationLedgerEntry entry = new AccountMigrationLedgerEntry(
            sourceSystem, legalEntityId, sourceAccountId, targetAccountId, contentDigest, migratedAt);
        entry.ledgerId = ledgerId;
        return entry;
    }

    public UUID ledgerId() {
        return ledgerId;
    }

    public String sourceSystem() {
        return sourceSystem;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public UUID sourceAccountId() {
        return sourceAccountId;
    }

    public UUID targetAccountId() {
        return targetAccountId;
    }

    public String contentDigest() {
        return contentDigest;
    }

    public Instant migratedAt() {
        return migratedAt;
    }
}
