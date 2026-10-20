package com.scrooge.crm.clientmanagement.domain.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Metadata-only business-event intent (for example {@code TransactionsImported}). Delivered
 * independently of security audit; contains no transaction amounts, descriptions, or raw payloads.
 */
@Entity
@Table(name = "business_event_outbox")
public class BusinessEventOutbox {

    public enum DeliveryState {
        PENDING,
        IN_PROGRESS,
        DELIVERED,
        FAILED
    }

    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "event_type", nullable = false, updatable = false, length = 64)
    private String eventType;

    @Column(name = "aggregate_type", nullable = false, updatable = false, length = 64)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, updatable = false)
    private UUID aggregateId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    // JSON JDBC type mapping so Hibernate binds this String as a PostgreSQL jsonb value.
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Column(name = "deduplication_key", nullable = false, updatable = false, length = 200)
    private String deduplicationKey;

    @Column(name = "delivery_state", nullable = false, length = 16)
    private String deliveryState;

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

    protected BusinessEventOutbox() {
    }

    public BusinessEventOutbox(
        String eventType,
        String aggregateType,
        UUID aggregateId,
        String legalEntityId,
        String payload,
        String deduplicationKey,
        Instant createdAt
    ) {
        requireText(eventType, "event type");
        requireText(aggregateType, "aggregate type");
        requireText(legalEntityId, "legal entity ID");
        requireText(payload, "payload");
        requireText(deduplicationKey, "deduplication key");
        if (aggregateId == null) {
            throw new IllegalArgumentException("aggregate ID is required");
        }
        if (createdAt == null) {
            throw new IllegalArgumentException("creation instant is required");
        }
        this.eventId = UUID.randomUUID();
        this.eventType = eventType;
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.legalEntityId = legalEntityId;
        this.payload = payload;
        this.deduplicationKey = deduplicationKey;
        this.deliveryState = DeliveryState.PENDING.name();
        this.createdAt = createdAt;
        this.availableAt = createdAt;
    }

    public void delivered(Instant at) {
        if (!DeliveryState.IN_PROGRESS.name().equals(deliveryState)) {
            throw new IllegalStateException("business event is not in progress");
        }
        this.deliveryState = DeliveryState.DELIVERED.name();
        this.deliveredAt = at;
        this.lastAttemptAt = at;
    }

    public void attempted(Instant at) {
        if (!DeliveryState.PENDING.name().equals(deliveryState)) {
            throw new IllegalStateException("business event is not pending");
        }
        deliveryState = DeliveryState.IN_PROGRESS.name();
        attemptCount++;
        lastAttemptAt = at;
    }

    public void retryAt(Instant at) {
        requireInProgress();
        deliveryState = DeliveryState.PENDING.name();
        availableAt = at;
    }

    public void failed() {
        requireInProgress();
        deliveryState = DeliveryState.FAILED.name();
    }

    private void requireInProgress() {
        if (!DeliveryState.IN_PROGRESS.name().equals(deliveryState)) {
            throw new IllegalStateException("business event is not in progress");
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

    public String eventType() {
        return eventType;
    }

    public String aggregateType() {
        return aggregateType;
    }

    public UUID aggregateId() {
        return aggregateId;
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public String payload() {
        return payload;
    }

    public String deduplicationKey() {
        return deduplicationKey;
    }

    public String deliveryState() {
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
