package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "crm.client.business-events.dispatcher-enabled",
    havingValue = "true", matchIfMissing = true)
public class BusinessEventOutboxScheduler {
    private final BusinessEventOutboxDispatcher dispatcher;

    public BusinessEventOutboxScheduler(BusinessEventOutboxDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${crm.client.business-events.dispatcher-interval-ms:5000}")
    public void run() {
        dispatcher.dispatchPending();
    }
}
