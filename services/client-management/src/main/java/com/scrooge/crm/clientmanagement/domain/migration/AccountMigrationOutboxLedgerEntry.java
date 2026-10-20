package com.scrooge.crm.clientmanagement.domain.migration;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Digest evidence for one migrated audit, reservation, or notification source row. */
@Entity
@Table(name = "account_migration_outbox_ledger")
public class AccountMigrationOutboxLedgerEntry {

    @Id
    @Column(name = "ledger_id", nullable = false, updatable = false)
    private UUID ledgerId;

    @Column(name = "source_system", nullable = false, updatable = false, length = 64)
    private String sourceSystem;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_row_type", nullable = false, updatable = false, length = 20)
    private AccountMigrationRowType sourceRowType;

    @Column(name = "source_row_id", nullable = false, updatable = false)
    private UUID sourceRowId;

    @Column(name = "target_row_id", nullable = false, updatable = false)
    private UUID targetRowId;

    @Column(name = "content_digest", nullable = false, updatable = false, length = 64)
    private String contentDigest;

    @Column(name = "migrated_at", nullable = false, updatable = false)
    private Instant migratedAt;

    protected AccountMigrationOutboxLedgerEntry() {
    }

    public AccountMigrationOutboxLedgerEntry(
        String sourceSystem,
        String legalEntityId,
        AccountMigrationRowType sourceRowType,
        UUID sourceRowId,
        UUID targetRowId,
        String contentDigest,
        Instant migratedAt
    ) {
        if (sourceSystem == null || sourceSystem.isBlank() || legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("source system and legal entity are required");
        }
        if (sourceRowType == null || sourceRowId == null || targetRowId == null || migratedAt == null) {
            throw new IllegalArgumentException("row identity and migration instant are required");
        }
        if (contentDigest == null || !contentDigest.matches("^[0-9a-f]{64}$")) {
            throw new IllegalArgumentException("content digest must be lowercase SHA-256 hex");
        }
        this.ledgerId = UUID.randomUUID();
        this.sourceSystem = sourceSystem;
        this.legalEntityId = legalEntityId;
        this.sourceRowType = sourceRowType;
        this.sourceRowId = sourceRowId;
        this.targetRowId = targetRowId;
        this.contentDigest = contentDigest;
        this.migratedAt = migratedAt;
    }

    public UUID ledgerId() { return ledgerId; }
    public String sourceSystem() { return sourceSystem; }
    public String legalEntityId() { return legalEntityId; }
    public AccountMigrationRowType sourceRowType() { return sourceRowType; }
    public UUID sourceRowId() { return sourceRowId; }
    public UUID targetRowId() { return targetRowId; }
    public String contentDigest() { return contentDigest; }
    public Instant migratedAt() { return migratedAt; }
}
