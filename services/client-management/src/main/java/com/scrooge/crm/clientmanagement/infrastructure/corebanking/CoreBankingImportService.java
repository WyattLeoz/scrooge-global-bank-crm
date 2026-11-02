package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

import com.scrooge.crm.clientmanagement.domain.importing.CoreBankingException;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpoint;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunLifecycleService;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePage;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePort;
import com.scrooge.crm.clientmanagement.infrastructure.config.CoreBankingProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs one bounded, resumable core-banking import. The run starts from the last committed cursor,
 * fetches one page at a time and never loads an unbounded snapshot, and commits each page
 * independently through {@link ImportPageProcessor}.
 *
 * <p>
 * If the first page fails the run is {@code FAILED} and the committed cursor is unchanged. If an
 * earlier page commits and a later page fails, the run is {@code PARTIALLY_SUCCESSFUL} and the
 * committed cursor stays at the last page that fully committed, so the next run resumes there
 * without repeating history or skipping a change. Only a safe failure category is logged; tokens,
 * secrets, amounts, and payloads are never logged.
 *
 * <p>
 * Only one run imports at a time: a run that cannot take the {@link ImportRunLock} returns without
 * starting, so it records no run, no audit and no failure.
 *
 * <p>
 * This orchestrator lives in the infrastructure layer because it depends on trusted core-banking
 * configuration, which the domain layer must not reference.
 */
@Service
public class CoreBankingImportService {

    private static final Logger log = LoggerFactory.getLogger(CoreBankingImportService.class);

    private final SourceChangePort pageSource;
    private final ImportCheckpointRepository checkpoints;
    private final ImportPageProcessor pageProcessor;
    private final ImportRunLifecycleService lifecycle;
    private final ImportRunLock runLock;
    private final LegalEntityContext legalEntity;
    private final CoreBankingProperties properties;
    private final Clock clock;
    private final Counter succeededCounter;
    private final Counter partiallySuccessfulCounter;
    private final Counter failedCounter;
    private final Counter skippedCounter;

    public CoreBankingImportService(
        SourceChangePort pageSource,
        ImportCheckpointRepository checkpoints,
        ImportPageProcessor pageProcessor,
        ImportRunLifecycleService lifecycle,
        ImportRunLock runLock,
        LegalEntityContext legalEntity,
        CoreBankingProperties properties,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.pageSource = pageSource;
        this.checkpoints = checkpoints;
        this.pageProcessor = pageProcessor;
        this.lifecycle = lifecycle;
        this.runLock = runLock;
        this.legalEntity = legalEntity;
        this.properties = properties;
        this.clock = clock;
        this.succeededCounter = meterRegistry.counter("crm.import.run.succeeded");
        this.partiallySuccessfulCounter = meterRegistry.counter("crm.import.run.partially-successful");
        this.failedCounter = meterRegistry.counter("crm.import.run.failed");
        this.skippedCounter = meterRegistry.counter("crm.import.run.skipped");
    }

    /**
     * Executes one import run to completion, returning its terminal summary, or empty when another
     * run holds the import lock and is already importing these changes.
     */
    @Transactional(propagation = Propagation.NEVER)
    public Optional<ImportRunSummary> importChanges() {
        String sourceSystem = properties.sourceSystem();
        Optional<ImportRunLock.Held> lock = runLock.tryAcquire(sourceSystem, legalEntity.id());
        if (lock.isEmpty()) {
            skippedCounter.increment();
            log.debug("Another import run holds the lock; this one is skipped");
            return Optional.empty();
        }
        try (ImportRunLock.Held held = lock.get()) {
            return Optional.of(run(sourceSystem));
        }
    }

    private ImportRunSummary run(String sourceSystem) {
        String cursor = committedCursor(sourceSystem);
        Instant startedAt = clock.instant();
        UUID runId = lifecycle.start(sourceSystem, legalEntity.id(), cursor, startedAt);

        int processed = 0;
        int accepted = 0;
        int rejected = 0;
        String committedCursor = cursor;
        boolean committedAnyPage = false;
        int pageIndex = 0;
        // A hard per-invocation page bound, so one run cannot exceed the configured budget while the
        // source keeps reporting more pages. Progress is durably persisted through the checkpoint
        // after every committed page, so the next invocation resumes from committedCursor without
        // repeating or skipping a change.
        int maxPages = properties.maxPagesPerRun();
        boolean boundedBeforeExhaustion = false;
        Set<String> rejectionCategories = new LinkedHashSet<>();

        try {
            while (true) {
                SourceChangePage page = pageSource.fetchPage(cursor);
                ImportPageProcessor.PageCommit commit = pageProcessor.commitPage(runId, cursor, page, pageIndex);
                processed += commit.processed();
                accepted += commit.accepted();
                rejected += commit.rejected();
                committedCursor = commit.committedCursor();
                rejectionCategories.addAll(commit.rejectionCategories());
                committedAnyPage = true;

                boolean sourceHasMore = page.hasMore() && page.nextCursor() != null;
                if (!sourceHasMore) {
                    break;
                }
                if (pageIndex + 1 >= maxPages) {
                    boundedBeforeExhaustion = true;
                    log.info("Import run {} reached the per-run page bound of {} pages at cursor {}; the "
                        + "next invocation resumes from the committed checkpoint", runId, maxPages,
                        committedCursor);
                    break;
                }
                cursor = page.nextCursor();
                pageIndex++;
            }
        } catch (RuntimeException failure) {
            ImportRunStatus status = committedAnyPage
                ? ImportRunStatus.PARTIALLY_SUCCESSFUL : ImportRunStatus.FAILED;
            complete(runId, status, committedCursor, failure,
                new ImportRunLifecycleService.CompletionEvidence(startedAt, clock.instant(), processed,
                    accepted, rejected, rejectionCategories));
            return new ImportRunSummary(runId, status, processed, accepted, rejected, committedCursor);
        }

        // A bounded run is PARTIALLY_SUCCESSFUL even with zero rejections, because the source had
        // more changes than this invocation was allowed to consume.
        ImportRunStatus status = rejected > 0 || boundedBeforeExhaustion
            ? ImportRunStatus.PARTIALLY_SUCCESSFUL : ImportRunStatus.SUCCEEDED;
        complete(runId, status, committedCursor, null,
            new ImportRunLifecycleService.CompletionEvidence(startedAt, clock.instant(), processed,
                accepted, rejected, rejectionCategories));
        return new ImportRunSummary(runId, status, processed, accepted, rejected, committedCursor);
    }

    private void complete(UUID runId, ImportRunStatus status, String committedCursor,
        RuntimeException failure, ImportRunLifecycleService.CompletionEvidence evidence) {
        String reasonCategory = failure instanceof CoreBankingException coreBanking
            ? coreBanking.category().name() : failure == null ? null : "INTERNAL_FAILURE";
        lifecycle.complete(runId, status, reasonCategory, evidence);

        if (status == ImportRunStatus.SUCCEEDED) {
            succeededCounter.increment();
        } else if (status == ImportRunStatus.PARTIALLY_SUCCESSFUL) {
            partiallySuccessfulCounter.increment();
        } else {
            failedCounter.increment();
        }

        if (failure != null) {
            String category = reasonCategory == null ? "INTERNAL_FAILURE" : reasonCategory;
            log.error("IMPORT ALERT: run {} {} at cursor {}. Failure category: {}",
                runId, status, committedCursor, category);
        } else {
            log.info("Import run {} completed as {}", runId, status);
        }
    }

    private String committedCursor(String sourceSystem) {
        Optional<ImportCheckpoint> checkpoint =
            checkpoints.findBySourceSystemAndLegalEntityId(sourceSystem, legalEntity.id());
        return checkpoint.map(ImportCheckpoint::committedCursor).orElse(null);
    }

}
