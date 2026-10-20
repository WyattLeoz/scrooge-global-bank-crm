package com.scrooge.crm.clientmanagement.domain.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Durable local audit intent for a core-banking import run outcome or a cursor reset/rewind
 * operation. It stores only actor, action, outcome, run correlation, reason category, and occurrence
 * instant. It is immutable, delivered independently of transaction-read and account audit, and is
 * never selected by the import retention cleanup.
 */
@Entity
@Table(name = "import_audit_outbox")
public class ImportAuditOutbox {

    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "operation_id", nullable = false, updatable = false, length = 128)
    private String operationId;

    @Column(name = "correlation_id", nullable = false, updatable = false, length = 128)
    private String correlationId;

    @Column(name = "actor_id", nullable = false, updatable = false, length = 128)
    private String actorId;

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

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_status", nullable = false, length = 20)
    private AccountAuditDeliveryStatus deliveryStatus;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "last_error_category", length = 40)
    private String lastErrorCategory;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "redrive_count", nullable = false)
    private int redriveCount;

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
        requireText(operationId, "operation ID");
        requireText(correlationId, "correlation ID");
        requireText(actorId, "actor ID");
        this.eventId = eventId;
        this.operationId = operationId;
        this.correlationId = correlationId;
        this.actorId = actorId;
        this.runId = runId;
        this.action = action;
        this.outcome = outcome.name();
        this.reasonCategory = reasonCategory;
        this.sanitizedPayload = sanitizedPayload;
        this.occurredAt = occurredAt;
        this.deliveryStatus = AccountAuditDeliveryStatus.PENDING;
        this.nextAttemptAt = occurredAt;
    }

    public void delivered(Instant at) {
        requirePending();
        deliveredAt = at;
        deliveryStatus = AccountAuditDeliveryStatus.DELIVERED;
        lastErrorCategory = null;
        failedAt = null;
    }

    public void attempted() {
        requirePending();
        attempts++;
    }

    public void retryAt(Instant at, String errorCategory) {
        requirePending();
        deliveryStatus = AccountAuditDeliveryStatus.PENDING;
        nextAttemptAt = at;
        lastErrorCategory = errorCategory;
    }

    public void failed(Instant at, String errorCategory) {
        requirePending();
        deliveryStatus = AccountAuditDeliveryStatus.FAILED;
        failedAt = at;
        lastErrorCategory = errorCategory;
    }

    public void redrive(Instant at) {
        if (deliveryStatus != AccountAuditDeliveryStatus.FAILED) {
            throw new IllegalStateException("only failed import audit events can be redriven");
        }
        deliveryStatus = AccountAuditDeliveryStatus.PENDING;
        nextAttemptAt = at;
        failedAt = null;
        lastErrorCategory = null;
        attempts = 0;
        redriveCount++;
    }

    private void requirePending() {
        if (deliveryStatus != AccountAuditDeliveryStatus.PENDING) {
            throw new IllegalStateException("import audit event is not pending delivery");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }

    public UUID eventId() {
        return eventId;
    }

    public String operationId() {
        return operationId;
    }

    public String correlationId() {
        return correlationId;
    }

    public String actorId() {
        return actorId;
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

    public Instant occurredAt() {
        return occurredAt;
    }

    public Instant deliveredAt() {
        return deliveredAt;
    }

    public int attempts() {
        return attempts;
    }

    public AccountAuditDeliveryStatus deliveryStatus() {
        return deliveryStatus;
    }

    public Instant nextAttemptAt() {
        return nextAttemptAt;
    }

    public String lastErrorCategory() {
        return lastErrorCategory;
    }

    public Instant failedAt() {
        return failedAt;
    }

    public int redriveCount() {
        return redriveCount;
    }
}
