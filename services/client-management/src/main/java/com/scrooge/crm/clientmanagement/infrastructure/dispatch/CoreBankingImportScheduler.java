package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * In-process core-banking import trigger. <strong>Disabled by default.</strong> Runtime scheduling
 * is owned by infrastructure (EventBridge Scheduler invoking the Client Management worker); enabling
 * this in-process timer would duplicate the trigger. It exists so a single-deployment environment
 * can run the same import entry point without infrastructure.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(
    name = "crm.client.import.enabled",
    havingValue = "true",
    matchIfMissing = false
)
public class CoreBankingImportScheduler {

    private static final Logger log = LoggerFactory.getLogger(CoreBankingImportScheduler.class);

    private final CoreBankingImportService importService;

    public CoreBankingImportScheduler(CoreBankingImportService importService) {
        this.importService = importService;
    }

    @Scheduled(fixedDelayString = "${crm.client.import.interval-ms:3600000}")
    public void run() {
        try {
            importService.importChanges();
        } catch (Exception failure) {
            log.error("Error in scheduled core-banking import run: {}", failure.getMessage(), failure);
        }
    }
}
