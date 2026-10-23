package com.scrooge.crm.engagementoutreach.domain.event;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

/** Delivery of one event to one subscriber. Each subscriber retries on its own schedule. */
@Entity
@Table(name = "event_delivery")
public class EventDelivery {

    @EmbeddedId
    private Id id;

    @Enumerated(EnumType.STRING)
    private DeliveryState state;

    private int attempts;

    /** Not picked up before this instant; pushed back after each failure. */
    private Instant availableAt;

    private Instant deliveredAt;

    private String lastError;

    protected EventDelivery() {
    }

    public EventDelivery(Id id, Instant availableAt) {
        this.id = id;
        this.state = DeliveryState.PENDING;
        this.availableAt = availableAt;
    }

    public Id getId() {
        return id;
    }

    public DeliveryState getState() {
        return state;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getAvailableAt() {
        return availableAt;
    }

    public Instant getDeliveredAt() {
        return deliveredAt;
    }

    public String getLastError() {
        return lastError;
    }

    /** {@code subscriber} names the consumer, for example {@code SHARED_AUDIT}. */
    @Embeddable
    public record Id(UUID eventId, String subscriber) implements Serializable {
    }
}
