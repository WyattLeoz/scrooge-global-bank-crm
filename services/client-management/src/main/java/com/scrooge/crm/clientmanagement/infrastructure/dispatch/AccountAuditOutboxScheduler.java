package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Delivers retained account audit intent to the User Management shared audit store. Enabled by
 * default through its own flag, independent of notification mapping.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "crm.client.account-audit.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
public class AccountAuditOutboxScheduler {

    private static final Logger log = LoggerFactory.getLogger(AccountAuditOutboxScheduler.class);

    private final AccountAuditOutboxDispatcher dispatcher;

    public AccountAuditOutboxScheduler(AccountAuditOutboxDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${crm.client.account-audit.dispatcher.interval-ms:5000}")
    public void run() {
        try {
            int dispatched = dispatcher.dispatchPendingAccountAuditEvents();
            if (dispatched > 0) {
                log.debug("Account audit scheduler dispatched {} events", dispatched);
            }
        } catch (Exception failure) {
            log.error("Error in scheduled account audit dispatcher run: {}", failure.getMessage(), failure);
        }
    }
}
