package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Delivers retained import lifecycle and cursor maintenance audit intent to the User Management
 * shared audit store. Enabled by default through its own flag, independent of the transaction-read,
 * account, and client audit dispatchers.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(
    name = "crm.client.import-audit.dispatcher.enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class ImportAuditOutboxScheduler {

    private static final Logger log = LoggerFactory.getLogger(ImportAuditOutboxScheduler.class);

    private final ImportAuditOutboxDispatcher dispatcher;

    public ImportAuditOutboxScheduler(ImportAuditOutboxDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${crm.client.import-audit.dispatcher.interval-ms:5000}")
    public void run() {
        try {
            int dispatched = dispatcher.dispatchPendingImportAuditEvents();
            if (dispatched > 0) {
                log.debug("Import audit scheduler dispatched {} events", dispatched);
            }
        } catch (Exception failure) {
            log.error("Error in scheduled import audit dispatcher run: {}", failure.getMessage(), failure);
        }
    }
}
