package com.scrooge.crm.engagementoutreach.domain.event;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

/**
 * An event in the outbox, written in the same transaction as the change it describes. Each
 * subscriber gets its own {@link EventDelivery} row (spec §12.1).
 */
@Entity
@Table(name = "domain_event")
public class DomainEvent {

    @Id
    private UUID eventId;

    private String eventType;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    private int eventVersion;

    private UUID clientId;

    private String actorId;

    private String correlationId;

    private Instant occurredAt;

    /** Never contains attempt notes. */
    @JdbcTypeCode(SqlTypes.JSON)
    private JsonNode payload;

    protected DomainEvent() {
    }

    public DomainEvent(UUID eventId, String eventType, int eventVersion, UUID clientId, String actorId,
            String correlationId, Instant occurredAt, JsonNode payload) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.eventVersion = eventVersion;
        this.clientId = clientId;
        this.actorId = actorId;
        this.correlationId = correlationId;
        this.occurredAt = occurredAt;
        this.payload = payload;
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public int getEventVersion() {
        return eventVersion;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getActorId() {
        return actorId;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public JsonNode getPayload() {
        return payload.deepCopy();
    }
}
