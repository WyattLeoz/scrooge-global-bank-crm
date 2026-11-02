package com.scrooge.crm.clientmanagement.domain.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Sanitized record-rejection evidence. The {@code redactedPayload} is already sanitized by the
 * caller; raw source payloads and secrets are never stored here. A rejected bank file line also keeps
 * its line number and the name of the field that failed. Retained for 30 days via {@code expiresAt}.
 */
@Entity
@Table(name = "import_rejection")
public class ImportRejection {

    public static final Duration RETENTION = Duration.ofDays(30);

    @Id
    @Column(name = "rejection_id", nullable = false, updatable = false)
    private UUID rejectionId;

    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(name = "source_system", nullable = false, updatable = false, length = 64)
    private String sourceSystem;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Column(name = "source_record_key", length = 200)
    private String sourceRecordKey;

    @Column(name = "reason_code", nullable = false, length = 64)
    private String reasonCode;

    @Column(name = "reason_detail", length = 500)
    private String reasonDetail;

    @Column(name = "redacted_payload")
    private String redactedPayload;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "line_number", updatable = false)
    private Integer lineNumber;

    @Column(name = "field_name", updatable = false, length = 64)
    private String fieldName;

    protected ImportRejection() {
    }

    public ImportRejection(
        UUID runId,
        String sourceSystem,
        String legalEntityId,
        String sourceRecordKey,
        String reasonCode,
        String reasonDetail,
        String redactedPayload,
        Instant occurredAt
    ) {
        if (runId == null) {
            throw new IllegalArgumentException("run ID is required");
        }
        if (sourceSystem == null || sourceSystem.isBlank()) {
            throw new IllegalArgumentException("source system is required");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legal entity ID is required");
        }
        if (reasonCode == null || reasonCode.isBlank()) {
            throw new IllegalArgumentException("reason code is required");
        }
        if (occurredAt == null) {
            throw new IllegalArgumentException("occurrence instant is required");
        }
        this.rejectionId = UUID.randomUUID();
        this.runId = runId;
        this.sourceSystem = sourceSystem;
        this.legalEntityId = legalEntityId;
        this.sourceRecordKey = sourceRecordKey;
        this.reasonCode = reasonCode;
        this.reasonDetail = reasonDetail;
        this.redactedPayload = redactedPayload;
        this.occurredAt = occurredAt;
        this.expiresAt = occurredAt.plus(RETENTION);
    }

    /**
     * A rejected bank file line: the line it was on and the field that failed, a column name and
     * never a value. Either may be null when it does not apply.
     */
    public ImportRejection(
        UUID runId,
        String sourceSystem,
        String legalEntityId,
        String sourceRecordKey,
        String reasonCode,
        String reasonDetail,
        Integer lineNumber,
        String fieldName,
        Instant occurredAt
    ) {
        this(runId, sourceSystem, legalEntityId, sourceRecordKey, reasonCode, reasonDetail, null, occurredAt);
        if (lineNumber != null && lineNumber < 1) {
            throw new IllegalArgumentException("a line number starts at 1");
        }
        this.lineNumber = lineNumber;
        this.fieldName = fieldName;
    }

    public UUID rejectionId() {
        return rejectionId;
    }

    public UUID runId() {
        return runId;
    }

    public String sourceSystem() {
        return sourceSystem;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public String sourceRecordKey() {
        return sourceRecordKey;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String reasonDetail() {
        return reasonDetail;
    }

    public String redactedPayload() {
        return redactedPayload;
    }

    public Instant occurredAt() {
        return occurredAt;
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public Integer lineNumber() {
        return lineNumber;
    }

    public String fieldName() {
        return fieldName;
    }
}
