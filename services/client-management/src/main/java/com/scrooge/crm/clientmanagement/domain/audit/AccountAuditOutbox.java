package com.scrooge.crm.clientmanagement.domain.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Account-scoped audit intent. Ported from Account Management's {@code audit_outbox}: the same
 * record doubles as the account-creation idempotency ledger keyed by
 * {@code (operation_id, action, actor_id)}.
 */
@Entity
@Table(name = "account_audit_outbox")
public class AccountAuditOutbox {

    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "operation_id", nullable = false, updatable = false, length = 128)
    private String operationId;

    @Column(name = "correlation_id", nullable = false, updatable = false, length = 128)
    private String correlationId;

    @Column(name = "actor_id", nullable = false, updatable = false, length = 128)
    private String actorId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    // Null for collection reads that must not invent an account identifier.
    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    @Column(name = "action", nullable = false, updatable = false, length = 40)
    private String action;

    @Column(name = "outcome", nullable = false, updatable = false, length = 20)
    private String outcome;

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

    protected AccountAuditOutbox() {
    }

    public AccountAuditOutbox(
        UUID eventId,
        String operationId,
        String correlationId,
        String actorId,
        UUID clientId,
        UUID accountId,
        String action,
        String outcome,
        Instant occurredAt
    ) {
        if (eventId == null || clientId == null || occurredAt == null) {
            throw new IllegalArgumentException("account audit event fields are required");
        }
        requireText(operationId, "operation ID");
        requireText(correlationId, "correlation ID");
        requireText(actorId, "actor ID");
        requireText(action, "action");
        requireText(outcome, "outcome");
        this.eventId = eventId;
        this.operationId = operationId;
        this.correlationId = correlationId;
        this.actorId = actorId;
        this.clientId = clientId;
        this.accountId = accountId;
        this.action = action;
        this.outcome = outcome;
        this.occurredAt = occurredAt;
        this.deliveryStatus = AccountAuditDeliveryStatus.PENDING;
        this.nextAttemptAt = occurredAt;
    }

    /**
     * Rebuilds a persisted audit outbox row verbatim, including its delivery state and counters.
     * Used only by the one-shot account migrator so pending delivery intent is preserved exactly.
     */
    public static AccountAuditOutbox reconstruct(
        UUID eventId,
        String operationId,
        String correlationId,
        String actorId,
        UUID clientId,
        UUID accountId,
        String action,
        String outcome,
        Instant occurredAt,
        Instant deliveredAt,
        int attempts,
        AccountAuditDeliveryStatus deliveryStatus,
        Instant nextAttemptAt,
        String lastErrorCategory,
        Instant failedAt,
        int redriveCount
    ) {
        AccountAuditOutbox outbox = new AccountAuditOutbox(eventId, operationId, correlationId, actorId,
            clientId, accountId, action, outcome, occurredAt);
        outbox.deliveredAt = deliveredAt;
        outbox.attempts = attempts;
        outbox.deliveryStatus = deliveryStatus;
        outbox.nextAttemptAt = nextAttemptAt;
        outbox.lastErrorCategory = lastErrorCategory;
        outbox.failedAt = failedAt;
        outbox.redriveCount = redriveCount;
        return outbox;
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
            throw new IllegalStateException("only failed account audit events can be redriven");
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
            throw new IllegalStateException("account audit event is not pending delivery");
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

    public UUID clientId() {
        return clientId;
    }

    public UUID accountId() {
        return accountId;
    }

    public String action() {
        return action;
    }

    public String outcome() {
        return outcome;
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
