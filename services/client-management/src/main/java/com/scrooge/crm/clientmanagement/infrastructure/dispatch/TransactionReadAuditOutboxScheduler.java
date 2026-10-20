package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Delivers retained transaction read audit intent to the User Management shared audit store.
 * Enabled by default through its own flag, independent of the account and client audit dispatchers.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(
    name = "crm.client.transaction-read-audit.dispatcher.enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class TransactionReadAuditOutboxScheduler {

    private static final Logger log = LoggerFactory.getLogger(TransactionReadAuditOutboxScheduler.class);

    private final TransactionReadAuditOutboxDispatcher dispatcher;

    public TransactionReadAuditOutboxScheduler(TransactionReadAuditOutboxDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${crm.client.transaction-read-audit.dispatcher.interval-ms:5000}")
    public void run() {
        try {
            int dispatched = dispatcher.dispatchPendingTransactionReadAuditEvents();
            if (dispatched > 0) {
                log.debug("Transaction read audit scheduler dispatched {} events", dispatched);
            }
        } catch (Exception failure) {
            log.error("Error in scheduled transaction read audit dispatcher run: {}", failure.getMessage(), failure);
        }
    }
}
