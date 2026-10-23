package com.scrooge.crm.clientmanagement.domain.audit;

import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import java.time.Instant;
import java.util.UUID;

/**
 * The identity and delivery-state columns shared by the account, import and transaction-read audit
 * outboxes (each keeps its own table), and the delivery state machine: pending, attempted, retried,
 * delivered, failed and redriven. Every attempt is counted, so an exhausted event records exactly its
 * configured number of attempts.
 */
@MappedSuperclass
public abstract class AuditDeliveryOutbox {

    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "operation_id", nullable = false, updatable = false, length = 128)
    private String operationId;

    @Column(name = "correlation_id", nullable = false, updatable = false, length = 128)
    private String correlationId;

    @Column(name = "actor_id", nullable = false, updatable = false, length = 128)
    private String actorId;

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

    protected AuditDeliveryOutbox() {
    }

    /** Callers validate their own required fields first; this checks the shared identity text. */
    protected AuditDeliveryOutbox(UUID eventId, String operationId, String correlationId, String actorId,
        Instant occurredAt) {
        requireText(operationId, "operation ID");
        requireText(correlationId, "correlation ID");
        requireText(actorId, "actor ID");
        this.eventId = eventId;
        this.operationId = operationId;
        this.correlationId = correlationId;
        this.actorId = actorId;
        this.occurredAt = occurredAt;
        this.deliveryStatus = AccountAuditDeliveryStatus.PENDING;
        this.nextAttemptAt = occurredAt;
    }

    /** The outbox's name in error messages, for example {@code "account audit"}. */
    protected abstract String auditName();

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
            throw new IllegalStateException("only failed " + auditName() + " events can be redriven");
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
            throw new IllegalStateException(auditName() + " event is not pending delivery");
        }
    }

    protected static void requireText(String value, String name) {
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
