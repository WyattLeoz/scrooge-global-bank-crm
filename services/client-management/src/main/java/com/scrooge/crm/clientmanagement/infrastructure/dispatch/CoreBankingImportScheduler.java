package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * In-process core-banking import trigger. <strong>Disabled by default.</strong> Deployed
 * environments run the scheduled import task (EventBridge Scheduler starting
 * {@code CoreBankingImportApplication}) instead. It exists so a single-deployment environment can run
 * the same import entry point without infrastructure. Every task that enables it runs the timer, but
 * the import lock lets one run at a time and the others skip.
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
