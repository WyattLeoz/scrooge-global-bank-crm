package com.scrooge.crm.clientmanagement.domain.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * Committed opaque source cursor per (source system, legal-entity deployment). Exactly one row per
 * source within a deployment; a single import run advances it.
 */
@Entity
@Table(name = "import_checkpoint")
public class ImportCheckpoint {

    @Id
    @Column(name = "checkpoint_id", nullable = false, updatable = false)
    private UUID checkpointId;

    @Column(name = "source_system", nullable = false, updatable = false, length = 64)
    private String sourceSystem;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Column(name = "committed_cursor", length = 512)
    private String committedCursor;

    @Column(name = "last_run_id")
    private UUID lastRunId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "record_version", nullable = false)
    private long recordVersion;

    protected ImportCheckpoint() {
    }

    public ImportCheckpoint(String sourceSystem, String legalEntityId, Instant now) {
        if (sourceSystem == null || sourceSystem.isBlank()) {
            throw new IllegalArgumentException("source system is required");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legal entity ID is required");
        }
        if (now == null) {
            throw new IllegalArgumentException("timestamp is required");
        }
        this.checkpointId = UUID.randomUUID();
        this.sourceSystem = sourceSystem;
        this.legalEntityId = legalEntityId;
        this.updatedAt = now;
    }

    public void advance(String cursor, UUID runId, Instant now) {
        this.committedCursor = cursor;
        this.lastRunId = runId;
        this.updatedAt = now;
    }

    public UUID checkpointId() {
        return checkpointId;
    }

    public String sourceSystem() {
        return sourceSystem;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public String committedCursor() {
        return committedCursor;
    }

    public UUID lastRunId() {
        return lastRunId;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long recordVersion() {
        return recordVersion;
    }
}
