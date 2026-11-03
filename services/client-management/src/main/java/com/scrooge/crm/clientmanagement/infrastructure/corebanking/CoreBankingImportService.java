package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

import com.scrooge.crm.clientmanagement.domain.importing.CoreBankingException;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageCache;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpoint;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportFailure;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunLifecycleService;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePage;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePort;
import com.scrooge.crm.clientmanagement.infrastructure.config.CoreBankingProperties;
import com.scrooge.crm.clientmanagement.infrastructure.config.TransactionImportSource;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs one bounded, resumable core-banking import. The run starts from the last committed cursor,
 * fetches one page at a time and never loads an unbounded snapshot, and commits each page
 * independently through {@link ImportPageProcessor}.
 *
 * <p>
 * A run that could use none of what it read is {@code FAILED}: its first page failed, or every record
 * it read was rejected. If an earlier page read usable records and a later page fails, the run is
 * {@code PARTIALLY_SUCCESSFUL} and the committed cursor stays at the last page that fully committed,
 * so the next run resumes there without repeating history or skipping a change. A run that stops
 * early keeps why on its {@code import_run} row: the stage, the category, the page and a short
 * detail. The detail and the logs name exception types and code locations only; tokens, secrets,
 * amounts, payloads and exception messages from outside core banking are never kept or logged.
 *
 * <p>
 * Only one run imports at a time: a run that cannot take the {@link ImportRunLock} returns without
 * starting, so it records no run, no audit and no failure.
 *
 * <p>
 * This orchestrator lives in the infrastructure layer because it depends on trusted core-banking
 * configuration, which the domain layer must not reference. It is the transitional source, built only
 * with {@code crm.transaction-import.source=api}; bank files are the default.
 */
@Service
@ConditionalOnProperty(name = TransactionImportSource.PROPERTY, havingValue = TransactionImportSource.API)
public class CoreBankingImportService implements TransactionImportRunner {

    private final TransactionPageCache transactionPages;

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
        MeterRegistry meterRegistry,
        TransactionPageCache transactionPages
    ) {
        this.transactionPages = transactionPages;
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

    /** Imports, then clears the cached transaction pages, which may now be missing new changes. */
    @Override
    public ImportInvocation runImport() {
        try {
            return importChanges().map(summary -> ImportInvocation.of(List.of(summary)))
                .orElseGet(ImportInvocation::lockHeld);
        } finally {
            transactionPages.invalidateAll();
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

        ImportFailure.Stage stage = ImportFailure.Stage.FETCH;
        try {
            while (true) {
                stage = ImportFailure.Stage.FETCH;
                SourceChangePage page = pageSource.fetchPage(cursor);
                stage = ImportFailure.Stage.SAVE;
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
            ImportRunStatus status = ImportRunStatus.afterStoppingEarly(processed, rejected);
            ImportFailure cause = failureOf(failure, stage, pageIndex);
            complete(runId, status, committedCursor, cause,
                new ImportRunLifecycleService.CompletionEvidence(startedAt, clock.instant(), processed,
                    accepted, rejected, rejectionCategories));
            if (!(failure instanceof CoreBankingException)) {
                log.error("Import run {} internal failure trace:\n{}", runId, ImportFailureDescription.trace(failure));
            }
            return new ImportRunSummary(runId, status, processed, accepted, rejected, committedCursor);
        }

        ImportRunStatus status = terminalStatus(processed, rejected, boundedBeforeExhaustion);
        complete(runId, status, committedCursor, null,
            new ImportRunLifecycleService.CompletionEvidence(startedAt, clock.instant(), processed,
                accepted, rejected, rejectionCategories));
        return new ImportRunSummary(runId, status, processed, accepted, rejected, committedCursor);
    }

    /**
     * The status of a run that read to its end or to its page bound. Every record it read rejected is
     * a failure. Some rejected, or a bounded run that left changes for the next one, is partial, even
     * with zero rejections. Records already imported count as read but not accepted, so a replay that
     * finds nothing new is not a failure.
     */
    static ImportRunStatus terminalStatus(int processed, int rejected, boolean boundedBeforeExhaustion) {
        return ImportRunStatus.afterReading(processed, rejected, boundedBeforeExhaustion);
    }

    /**
     * Core-banking failures carry a safe category and message by contract. Anything else is an
     * internal failure, described by exception types and the code location only, since its message
     * may quote record values.
     */
    static ImportFailure failureOf(RuntimeException failure, ImportFailure.Stage stage, int pageIndex) {
        if (failure instanceof CoreBankingException coreBanking) {
            return new ImportFailure(stage, coreBanking.category().name(), coreBanking.getMessage(), pageIndex);
        }
        return new ImportFailure(stage, "INTERNAL_FAILURE", ImportFailureDescription.summary(failure), pageIndex);
    }

    private void complete(UUID runId, ImportRunStatus status, String committedCursor,
        ImportFailure failure, ImportRunLifecycleService.CompletionEvidence evidence) {
        lifecycle.complete(runId, status, failure, evidence);

        if (status == ImportRunStatus.SUCCEEDED) {
            succeededCounter.increment();
        } else if (status == ImportRunStatus.PARTIALLY_SUCCESSFUL) {
            partiallySuccessfulCounter.increment();
        } else {
            failedCounter.increment();
        }

        if (failure != null) {
            log.error("IMPORT ALERT: run {} {} at cursor {}. Failure: {} while {} page {}: {}",
                runId, status, committedCursor, failure.category(),
                failure.stage() == ImportFailure.Stage.FETCH ? "fetching" : "saving",
                failure.pageIndex() + 1, failure.detail());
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
