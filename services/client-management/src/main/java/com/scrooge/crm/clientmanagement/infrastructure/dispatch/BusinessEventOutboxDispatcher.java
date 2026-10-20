package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutboxRepository;
import com.scrooge.crm.clientmanagement.infrastructure.config.BusinessEventProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BusinessEventOutboxDispatcher {
    private static final Logger log = LoggerFactory.getLogger(BusinessEventOutboxDispatcher.class);
    private final BusinessEventOutboxRepository events;
    private final BusinessEventDeliveryPort delivery;
    private final BusinessEventProperties properties;
    private final Clock clock;

    public BusinessEventOutboxDispatcher(BusinessEventOutboxRepository events,
        BusinessEventDeliveryPort delivery, BusinessEventProperties properties, Clock clock) {
        this.events = events;
        this.delivery = delivery;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int dispatchPending() {
        Instant now = clock.instant();
        var pending = events.lockPendingBatch(now, properties.batchSize());
        int processed = 0;
        for (BusinessEventOutbox event : pending) {
            event.attempted(now);
            try {
                delivery.deliver(event);
                event.delivered(now);
            } catch (RuntimeException failure) {
                if (event.attemptCount() >= properties.maxDeliveryAttempts()) {
                    event.failed();
                    log.error("BUSINESS EVENT ALERT: event {} exhausted {} attempts",
                        event.eventId(), event.attemptCount());
                } else {
                    Duration delay = properties.backoffBase().multipliedBy(1L << (event.attemptCount() - 1));
                    event.retryAt(now.plus(delay));
                    log.warn("Transient business-event delivery failure for event {}, attempt {}",
                        event.eventId(), event.attemptCount());
                }
            }
            events.save(event);
            processed++;
        }
        return processed;
    }

}
