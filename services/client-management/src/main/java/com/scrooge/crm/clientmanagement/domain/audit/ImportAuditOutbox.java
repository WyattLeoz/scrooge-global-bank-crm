package com.scrooge.crm.clientmanagement.domain.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Durable local audit intent for a transaction import run's start or outcome (older rows may hold a
 * retired cursor reset). It stores only actor, action, outcome, run correlation, reason category, and occurrence
 * instant. It is immutable, delivered independently of transaction-read and account audit, and is
 * never selected by the import retention cleanup.
 */
@Entity
@Table(name = "import_audit_outbox")
public class ImportAuditOutbox extends AuditDeliveryOutbox {

    @Column(name = "run_id", updatable = false)
    private UUID runId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 40)
    private ImportAuditAction action;

    @Column(name = "outcome", nullable = false, updatable = false, length = 20)
    private String outcome;

    @Column(name = "reason_category", updatable = false, length = 40)
    private String reasonCategory;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "sanitized_payload", updatable = false, columnDefinition = "jsonb")
    private String sanitizedPayload;

    protected ImportAuditOutbox() {
    }

    public ImportAuditOutbox(UUID eventId, String operationId, String correlationId, String actorId,
        UUID runId, ImportAuditAction action, ImportAuditOutcome outcome, String reasonCategory,
        Instant occurredAt) {
        this(eventId, operationId, correlationId, actorId, runId, action, outcome, reasonCategory,
            occurredAt, null);
    }

    public ImportAuditOutbox(
        UUID eventId,
        String operationId,
        String correlationId,
        String actorId,
        UUID runId,
        ImportAuditAction action,
        ImportAuditOutcome outcome,
        String reasonCategory,
        Instant occurredAt,
        String sanitizedPayload
    ) {
        if (eventId == null || action == null || outcome == null || occurredAt == null) {
            throw new IllegalArgumentException("import audit event fields are required");
        }
        super(eventId, operationId, correlationId, actorId, occurredAt);
        this.runId = runId;
        this.action = action;
        this.outcome = outcome.name();
        this.reasonCategory = reasonCategory;
        this.sanitizedPayload = sanitizedPayload;
    }

    @Override
    protected String auditName() {
        return "import audit";
    }

    public UUID runId() {
        return runId;
    }

    public ImportAuditAction action() {
        return action;
    }

    public String outcome() {
        return outcome;
    }

    public String reasonCategory() {
        return reasonCategory;
    }

    public String sanitizedPayload() {
        return sanitizedPayload;
    }
}
