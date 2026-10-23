package com.scrooge.crm.engagementoutreach.domain.event;

/**
 * One consumer of domain events. Each subscriber gets its own delivery row per event, so it
 * retries on its own schedule. Delivery is at least once: use {@code eventId} to de-duplicate.
 * A new consumer is a new bean, not a change to the write path.
 */
public interface EventSubscriberPort {

    /** Stable name, stored in {@code event_delivery.subscriber}, e.g. {@code SHARED_AUDIT}. */
    String name();

    boolean accepts(EventType type);

    DeliveryResult deliver(DomainEvent event);
}
