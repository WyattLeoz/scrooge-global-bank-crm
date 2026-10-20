package com.scrooge.crm.clientmanagement.domain.audit;

import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadAction;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Durable local audit intent for a transaction read. Stores only actor, action, outcome,
 * identifiers, correlation ID, legal-entity deployment identity, reason category, and occurrence
 * instant. Amounts, descriptions, secrets, and raw source payloads never enter this record.
 *
 * <p>
 * The record is committed before the protected operation returns. An independent dispatcher
 * delivers it to the User Management-owned shared audit store with the same retry, redrive, and
 * terminal-failure behaviour as account audit intent.
 */
@Entity
@Table(name = "transaction_read_audit_outbox")
public class TransactionReadAuditOutbox {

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

    // Null for client-scoped collection reads that must not invent an account identifier.
    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    // Null for collection reads that must not invent a transaction identifier.
    @Column(name = "transaction_id", updatable = false)
    private UUID transactionId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 40)
    private TransactionReadAction action;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, updatable = false, length = 20)
    private TransactionReadAuditOutcome outcome;

    @Column(name = "reason_category", length = 40)
    private String reasonCategory;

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

    protected TransactionReadAuditOutbox() {
    }

    public TransactionReadAuditOutbox(
        UUID eventId,
        String operationId,
        String correlationId,
        String actorId,
        UUID clientId,
        UUID accountId,
        UUID transactionId,
        String legalEntityId,
        TransactionReadAction action,
        TransactionReadAuditOutcome outcome,
        String reasonCategory,
        Instant occurredAt
    ) {
        if (eventId == null || legalEntityId == null || action == null
            || outcome == null || occurredAt == null) {
            throw new IllegalArgumentException("transaction read audit event fields are required");
        }
        // An authorization-dependency failure or unresolved-detail denial may arrive before the
        // owning client is resolved; at least one resource identifier is always required.
        if (clientId == null && accountId == null && transactionId == null) {
            throw new IllegalArgumentException("transaction read audit event requires a resource identifier");
        }
        requireText(operationId, "operation ID");
        requireText(correlationId, "correlation ID");
        requireText(actorId, "actor ID");
        requireText(legalEntityId, "legal entity ID");
        this.eventId = eventId;
        this.operationId = operationId;
        this.correlationId = correlationId;
        this.actorId = actorId;
        this.clientId = clientId;
        this.accountId = accountId;
        this.transactionId = transactionId;
        this.legalEntityId = legalEntityId;
        this.action = action;
        this.outcome = outcome;
        this.reasonCategory = reasonCategory;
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
            throw new IllegalStateException("only failed transaction read audit events can be redriven");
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
            throw new IllegalStateException("transaction read audit event is not pending delivery");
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

    public UUID transactionId() {
        return transactionId;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public TransactionReadAction action() {
        return action;
    }

    public TransactionReadAuditOutcome outcome() {
        return outcome;
    }

    public String reasonCategory() {
        return reasonCategory;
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
