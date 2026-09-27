package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "crm.client.audit.dispatcher.enabled", havingValue = "true")
public class AuditOutboxScheduler {

    private static final Logger log = LoggerFactory.getLogger(AuditOutboxScheduler.class);

    private final AuditOutboxDispatcher dispatcher;

    public AuditOutboxScheduler(AuditOutboxDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${crm.client.audit.dispatcher.interval-ms:5000}")
    public void run() {
        try {
            int dispatched = dispatcher.dispatchAllPending();
            if (dispatched > 0) {
                log.debug("Audit outbox scheduler dispatched {} events", dispatched);
            }
        } catch (Exception e) {
            log.error("Error in scheduled audit outbox dispatcher run: {}", e.getMessage(), e);
        }
    }
}
