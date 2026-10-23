package com.scrooge.crm.engagementoutreach.domain.event;

import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes a domain event and one PENDING delivery per interested subscriber, in the caller's
 * transaction (transactional outbox, spec §12.1). If the business change rolls back, so does the
 * event; if it commits, the event will be delivered. It cannot be called outside a transaction.
 */
@Component
public class DomainEventPublisher {

    /** Attempt notes are free text about a person; they never leave the service (spec §12). */
    static final String FORBIDDEN_KEY = "notes";
    private static final String NO_CORRELATION = "none";

    private final DomainEventRepository events;
    private final EventDeliveryRepository deliveries;
    private final List<EventSubscriberPort> subscribers;
    private final ObjectMapper json;
    private final BusinessCalendar calendar;

    public DomainEventPublisher(DomainEventRepository events, EventDeliveryRepository deliveries,
            List<EventSubscriberPort> subscribers, ObjectMapper json, BusinessCalendar calendar) {
        this.events = events;
        this.deliveries = deliveries;
        this.subscribers = List.copyOf(subscribers);
        this.json = json;
        this.calendar = calendar;
    }

    /**
     * @param clientId null for events not about one client (campaign changes)
     * @param actorId a CRM user id, or {@code system:...}
     * @param payload plain values only; must not contain {@code notes} at any depth
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public DomainEvent publish(EventType type, UUID clientId, String actorId, Map<String, ?> payload) {
        JsonNode body = json.valueToTree(payload);
        if (containsKey(body, FORBIDDEN_KEY)) {
            throw new IllegalArgumentException("Event payloads must not contain " + FORBIDDEN_KEY);
        }
        String correlationId = MDC.get("correlationId");
        DomainEvent event = events.save(new DomainEvent(UUID.randomUUID(), type.name(), 1, clientId, actorId,
                correlationId == null ? NO_CORRELATION : correlationId, calendar.now(), body));
        for (EventSubscriberPort subscriber : subscribers) {
            if (subscriber.accepts(type)) {
                deliveries.save(new EventDelivery(new EventDelivery.Id(event.getEventId(), subscriber.name()),
                        event.getOccurredAt()));
            }
        }
        return event;
    }

    private static boolean containsKey(JsonNode node, String key) {
        if (node.isObject()) {
            for (var entry : node.properties()) {
                if (entry.getKey().equals(key) || containsKey(entry.getValue(), key)) {
                    return true;
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node.values()) {
                if (containsKey(child, key)) {
                    return true;
                }
            }
        }
        return false;
    }
}
