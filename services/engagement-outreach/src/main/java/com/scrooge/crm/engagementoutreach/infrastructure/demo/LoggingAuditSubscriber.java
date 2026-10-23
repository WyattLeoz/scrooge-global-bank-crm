package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import com.scrooge.crm.engagementoutreach.domain.event.DeliveryResult;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEvent;
import com.scrooge.crm.engagementoutreach.domain.event.EventSubscriberPort;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The shared-audit subscriber in demo mode: one structured log line per event instead of a
 * call to User Management, so demo mode exercises the whole outbox. The envelope is logged, not
 * the payload. Step 19 adds the real subscriber under the same name.
 */
public final class LoggingAuditSubscriber implements EventSubscriberPort {

    public static final String NAME = "SHARED_AUDIT";
    private static final Logger AUDIT = LoggerFactory.getLogger("outreach.audit");

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean accepts(EventType type) {
        return true;
    }

    @Override
    public DeliveryResult deliver(DomainEvent event) {
        AUDIT.info("audit event={} type={} client={} actor={} correlation={} occurredAt={}", event.getEventId(),
                event.getEventType(), event.getClientId(), event.getActorId(), event.getCorrelationId(),
                event.getOccurredAt());
        return DeliveryResult.DELIVERED;
    }
}
