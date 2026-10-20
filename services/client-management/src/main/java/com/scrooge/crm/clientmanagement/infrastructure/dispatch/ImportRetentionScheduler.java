package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.importing.ImportRetentionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled 30-day cleanup of operational import runs and rejections. Enabled by default; the sweep
 * never selects a transaction, a checkpoint, an audit outbox, or an immutable audit record.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(
    name = "crm.client.import-retention.enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class ImportRetentionScheduler {

    private static final Logger log = LoggerFactory.getLogger(ImportRetentionScheduler.class);

    private final ImportRetentionService retentionService;

    public ImportRetentionScheduler(ImportRetentionService retentionService) {
        this.retentionService = retentionService;
    }

    @Scheduled(fixedDelayString = "${crm.client.import-retention.interval-ms:3600000}")
    public void run() {
        try {
            retentionService.purgeExpired();
        } catch (Exception failure) {
            log.error("Error in scheduled import retention cleanup: {}", failure.getMessage(), failure);
        }
    }
}
