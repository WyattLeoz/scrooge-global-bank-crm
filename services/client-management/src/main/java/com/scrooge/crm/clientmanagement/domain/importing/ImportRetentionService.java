package com.scrooge.crm.clientmanagement.domain.importing;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Purges expired operational import data only. A run whose {@code expiresAt} has passed (30 days)
 * and its rejections are deleted; transactions, import checkpoints, import audit intent, and every
 * other audit outbox are left untouched, so transaction history and the security audit trail survive
 * retention.
 */
@Service
public class ImportRetentionService {

    private static final Logger log = LoggerFactory.getLogger(ImportRetentionService.class);

    private final ImportRunRepository runs;
    private final ImportRejectionRepository rejections;
    private final Clock clock;
    private final Counter purgedRunCounter;
    private final Counter purgedRejectionCounter;

    public ImportRetentionService(
        ImportRunRepository runs,
        ImportRejectionRepository rejections,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.runs = runs;
        this.rejections = rejections;
        this.clock = clock;
        this.purgedRunCounter = meterRegistry.counter("crm.import.retention.runs-purged");
        this.purgedRejectionCounter = meterRegistry.counter("crm.import.retention.rejections-purged");
    }

    /**
     * Deletes expired import runs and rejections. Returns the number of runs purged.
     */
    @Transactional
    public int purgeExpired() {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        List<ImportRejection> expiredRejections = rejections.findByExpiresAtBefore(now);
        if (!expiredRejections.isEmpty()) {
            rejections.deleteAll(expiredRejections);
            purgedRejectionCounter.increment(expiredRejections.size());
        }

        List<ImportRun> expiredRuns = runs.findByExpiresAtBefore(now);
        if (!expiredRuns.isEmpty()) {
            // Rejections referencing a purged run are removed by the existing ON DELETE CASCADE.
            runs.deleteAll(expiredRuns);
            purgedRunCounter.increment(expiredRuns.size());
        }

        int purged = expiredRuns.size();
        if (purged > 0 || !expiredRejections.isEmpty()) {
            log.info("Import retention purged {} expired runs and {} expired rejections",
                purged, expiredRejections.size());
        }
        return purged;
    }
}
