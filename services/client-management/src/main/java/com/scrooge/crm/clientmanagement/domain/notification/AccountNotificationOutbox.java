package com.scrooge.crm.clientmanagement.domain.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Account-scoped notification intent, written in the same database transaction as the account
 * mutation. It records intent only; recipient resolution and delivery belong to the consolidated
 * email pipeline, so no client PII is stored here.
 */
@Entity
@Table(name = "account_notification_outbox")
public class AccountNotificationOutbox {

    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "operation_id", nullable = false, updatable = false, length = 128)
    private String operationId;

    @Column(name = "correlation_id", nullable = false, updatable = false, length = 128)
    private String correlationId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, updatable = false, length = 40)
    private AccountNotificationEventType eventType;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "deduplication_key", nullable = false, updatable = false, length = 200)
    private String deduplicationKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_state", nullable = false, length = 16)
    private AccountNotificationDeliveryState deliveryState;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "available_at", nullable = false)
    private Instant availableAt;

    @Column(name = "last_attempt_at")
    private Instant lastAttemptAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    protected AccountNotificationOutbox() {
    }

    public AccountNotificationOutbox(
        AccountNotificationEventType eventType,
        UUID clientId,
        UUID accountId,
        String operationId,
        String correlationId,
        Instant occurredAt
    ) {
        if (eventType == null || clientId == null || accountId == null || occurredAt == null) {
            throw new IllegalArgumentException("account notification fields are required");
        }
        requireText(operationId, "operation ID");
        requireText(correlationId, "correlation ID");
        this.eventId = UUID.randomUUID();
        this.eventType = eventType;
        this.clientId = clientId;
        this.accountId = accountId;
        this.operationId = operationId;
        this.correlationId = correlationId;
        this.occurredAt = occurredAt;
        this.deduplicationKey = "account-notification:" + eventType.name().toLowerCase() + ":" + accountId;
        this.deliveryState = AccountNotificationDeliveryState.PENDING;
        this.createdAt = occurredAt;
        this.availableAt = occurredAt;
    }

    /**
     * Rebuilds a persisted notification outbox row verbatim, including its delivery state,
     * timestamps, and deduplication key. Used only by the one-shot account migrator so pending
     * delivery intent is preserved exactly.
     */
    public static AccountNotificationOutbox reconstruct(
        UUID eventId,
        String operationId,
        String correlationId,
        UUID clientId,
        UUID accountId,
        AccountNotificationEventType eventType,
        Instant occurredAt,
        String deduplicationKey,
        AccountNotificationDeliveryState deliveryState,
        int attemptCount,
        Instant createdAt,
        Instant availableAt,
        Instant lastAttemptAt,
        Instant deliveredAt
    ) {
        AccountNotificationOutbox outbox = new AccountNotificationOutbox(eventType, clientId, accountId,
            operationId, correlationId, occurredAt);
        outbox.eventId = eventId;
        outbox.deduplicationKey = deduplicationKey;
        outbox.deliveryState = deliveryState;
        outbox.attemptCount = attemptCount;
        outbox.createdAt = createdAt;
        outbox.availableAt = availableAt;
        outbox.lastAttemptAt = lastAttemptAt;
        outbox.deliveredAt = deliveredAt;
        return outbox;
    }

    /** Marks the intent as mapped onto the email outbox and delivered there. */
    public void delivered(Instant at) {
        if (at == null) {
            throw new IllegalArgumentException("delivery timestamp is required");
        }
        this.deliveryState = AccountNotificationDeliveryState.DELIVERED;
        this.deliveredAt = at;
        this.lastAttemptAt = at;
        this.attemptCount++;
    }

    /** Retains the intent for a later mapping attempt. */
    public void retry(Instant at) {
        if (at == null) {
            throw new IllegalArgumentException("retry timestamp is required");
        }
        this.deliveryState = AccountNotificationDeliveryState.PENDING;
        this.availableAt = at;
        this.lastAttemptAt = at;
        this.attemptCount++;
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

    public UUID clientId() {
        return clientId;
    }

    public UUID accountId() {
        return accountId;
    }

    public AccountNotificationEventType eventType() {
        return eventType;
    }

    public Instant occurredAt() {
        return occurredAt;
    }

    public String deduplicationKey() {
        return deduplicationKey;
    }

    public AccountNotificationDeliveryState deliveryState() {
        return deliveryState;
    }

    public int attemptCount() {
        return attemptCount;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant availableAt() {
        return availableAt;
    }

    public Instant lastAttemptAt() {
        return lastAttemptAt;
    }

    public Instant deliveredAt() {
        return deliveredAt;
    }
}
