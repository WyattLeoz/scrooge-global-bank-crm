package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "crm.email.dispatcher.enabled", havingValue = "true")
public class EmailOutboxScheduler {

    private static final Logger log = LoggerFactory.getLogger(EmailOutboxScheduler.class);

    private final EmailOutboxDispatcher dispatcher;

    public EmailOutboxScheduler(EmailOutboxDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${crm.email.dispatcher.interval-ms:5000}")
    public void run() {
        try {
            int dispatched = dispatcher.dispatchPendingEmails();
            if (dispatched > 0) {
                log.debug("Email outbox scheduler dispatched {} events", dispatched);
            }
        } catch (Exception e) {
            log.error("Error in scheduled email outbox dispatcher run: {}", e.getMessage(), e);
        }
    }
}
