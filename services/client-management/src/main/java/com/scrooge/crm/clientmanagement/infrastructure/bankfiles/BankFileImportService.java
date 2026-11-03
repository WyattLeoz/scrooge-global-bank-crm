package com.scrooge.crm.clientmanagement.infrastructure.bankfiles;

import com.scrooge.crm.clientmanagement.domain.importing.ImportFailure;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageCache;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunLifecycleService;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunLifecycleService.CompletionEvidence;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunLifecycleService.LineRejection;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import com.scrooge.crm.clientmanagement.domain.importing.SourceLine;
import com.scrooge.crm.clientmanagement.domain.importing.SourceRecordValidator;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFile;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileContentException;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileFailureCategory;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileParser;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileSourceException;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileStore;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.ClaimedBankFile;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.ParsedBankFile;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.shared.SanitizedJson;
import com.scrooge.crm.clientmanagement.infrastructure.config.TransactionImportSource;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportFailureDescription;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportInvocation;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportRunLock;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.TransactionImportRunner;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Imports the bank's transaction files, each as its own import run. One invocation takes the import
 * lock, then:
 *
 * <ol>
 *   <li><b>recovers</b> what a dead runner left: a file under {@code processing/} whose run finished
 *       is filed away; one whose run is still {@code RUNNING} has its run marked {@code FAILED} /
 *       {@code INTERRUPTED} first; any other {@code RUNNING} run is marked the same;</li>
 *   <li><b>lists</b> {@code inbound/} in name order, up to the per-run file limit. A listing failure
 *       is recorded as one failed run with no file; an empty inbox records nothing;</li>
 *   <li><b>claims</b> each file: its {@code RUNNING} run and start audit are written, then the file
 *       moves to {@code processing/<runId>/};</li>
 *   <li><b>reads and checks</b> the whole file before anything is saved: size, checksum, format,
 *       encoding, header and trailer. A file with the SHA-256 of one already imported is
 *       {@code SKIPPED}; a different file reusing an imported name fails;</li>
 *   <li><b>imports</b> its lines in chunks, each committed with its rejections and
 *       {@code TransactionsImported} event through {@link ImportPageProcessor#commitChunk};</li>
 *   <li><b>completes</b> the run by the shared status rules, writes the completion audit, and files
 *       the file under {@code processed/} or {@code failed/}, with {@code <name>.result.json} beside a
 *       failed or skipped one. A run that stopped for a transient reason (reading, saving, an internal
 *       error, an interruption) puts its file back in {@code inbound/} until it has stopped
 *       {@code max-attempts} times.</li>
 * </ol>
 *
 * <p>
 * Records are idempotent, so trying a file again is safe. Failure details, results and logs name
 * categories, counts, line numbers, field names, exception types and code locations only; no value
 * from a file is kept or logged.
 */
@Service
@Lazy
@ConditionalOnProperty(name = TransactionImportSource.PROPERTY, havingValue = TransactionImportSource.FILES,
    matchIfMissing = true)
public class BankFileImportService implements TransactionImportRunner {

    private final TransactionPageCache transactionPages;

    private static final Logger log = LoggerFactory.getLogger(BankFileImportService.class);

    private final BankFileStore store;
    private final ImportRunLifecycleService lifecycle;
    private final ImportPageProcessor processor;
    private final ImportRunRepository runs;
    private final ImportRunLock runLock;
    private final LegalEntityContext legalEntity;
    private final BankFileProperties properties;
    private final SanitizedJson json;
    private final Clock clock;
    private final BankFileParser parser;
    private final Counter succeededCounter;
    private final Counter partiallySuccessfulCounter;
    private final Counter failedCounter;
    private final Counter lockSkippedCounter;
    private final Counter duplicateCounter;
    private final Counter emptyInboxCounter;

    public BankFileImportService(
        BankFileStore store,
        ImportRunLifecycleService lifecycle,
        ImportPageProcessor processor,
        ImportRunRepository runs,
        ImportRunLock runLock,
        LegalEntityContext legalEntity,
        BankFileProperties properties,
        SanitizedJson json,
        Clock clock,
        MeterRegistry meterRegistry,
        TransactionPageCache transactionPages
    ) {
        this.transactionPages = transactionPages;
        this.store = store;
        this.lifecycle = lifecycle;
        this.processor = processor;
        this.runs = runs;
        this.runLock = runLock;
        this.legalEntity = legalEntity;
        this.properties = properties;
        this.json = json;
        this.clock = clock;
        this.parser = new BankFileParser(new SourceRecordValidator(properties.sourceSystem(), legalEntity.id()),
            properties.maxRecords(), properties.maxLineBytes());
        this.succeededCounter = meterRegistry.counter("crm.import.run.succeeded");
        this.partiallySuccessfulCounter = meterRegistry.counter("crm.import.run.partially-successful");
        this.failedCounter = meterRegistry.counter("crm.import.run.failed");
        this.lockSkippedCounter = meterRegistry.counter("crm.import.run.skipped");
        this.duplicateCounter = meterRegistry.counter("crm.import.file.duplicate");
        this.emptyInboxCounter = meterRegistry.counter("crm.import.inbox.empty");
    }

    /** Imports, then clears the cached transaction pages, which may now be missing new lines. */
    @Override
    public ImportInvocation runImport() {
        try {
            return importFiles();
        } finally {
            transactionPages.invalidateAll();
        }
    }

    /**
     * Imports what is waiting, returning a summary per file run (and per failed listing), or that
     * another run holds the import lock, in which case nothing is recorded.
     */
    @Transactional(propagation = Propagation.NEVER)
    public ImportInvocation importFiles() {
        String sourceSystem = properties.sourceSystem();
        var lock = runLock.tryAcquire(sourceSystem, legalEntity.id());
        if (lock.isEmpty()) {
            lockSkippedCounter.increment();
            log.debug("Another import run holds the lock; this one is skipped");
            return ImportInvocation.lockHeld();
        }
        try (ImportRunLock.Held held = lock.get()) {
            List<ImportRunSummary> completed = new ArrayList<>();
            List<BankFile> inbox;
            try {
                recover();
                inbox = store.list(properties.maxFilesPerRun());
            } catch (BankFileSourceException unreachable) {
                completed.add(recordUnreachable(unreachable));
                return ImportInvocation.of(completed);
            }
            if (inbox.isEmpty()) {
                emptyInboxCounter.increment();
                log.info("No bank files are waiting");
                return ImportInvocation.of(completed);
            }
            for (BankFile file : inbox) {
                completed.add(importFile(file));
            }
            return ImportInvocation.of(completed);
        }
    }

    private ImportRunSummary importFile(BankFile inbound) {
        Instant startedAt = clock.instant();
        UUID runId = lifecycle.startFile(properties.sourceSystem(), legalEntity.id(), inbound.name(),
            inbound.objectKey(), inbound.sizeBytes(), startedAt);
        BankFile claimed;
        try {
            claimed = store.claim(inbound, runId);
        } catch (BankFileSourceException unclaimed) {
            // The file is still in inbound/, so the next run tries it again.
            Outcome outcome = Outcome.stopped(ImportFailure.Stage.FETCH, unclaimed.category().name(),
                unclaimed.getMessage(), null);
            return complete(runId, inbound.name(), startedAt, outcome);
        }

        Outcome outcome;
        try {
            outcome = process(runId, claimed);
        } catch (RuntimeException internal) {
            log.error("Import run {} internal failure trace:\n{}", runId, ImportFailureDescription.trace(internal));
            outcome = Outcome.stopped(ImportFailure.Stage.VALIDATE, BankFileFailureCategory.INTERNAL_FAILURE.name(),
                ImportFailureDescription.summary(internal), null);
        }
        ImportRunSummary summary = complete(runId, inbound.name(), startedAt, outcome);
        fileAway(runId, claimed);
        return summary;
    }

    private Outcome process(UUID runId, BankFile claimed) {
        byte[] content;
        try {
            content = store.read(claimed, properties.maxFileBytes());
        } catch (BankFileSourceException unread) {
            boolean contentProblem = unread.category() == BankFileFailureCategory.CHECKSUM_MISMATCH
                || unread.category() == BankFileFailureCategory.FILE_TOO_LARGE;
            return Outcome.stopped(contentProblem ? ImportFailure.Stage.VALIDATE : ImportFailure.Stage.FETCH,
                unread.category().name(), unread.getMessage(), null);
        }

        String sha256 = sha256(content);
        ParsedBankFile parsed = null;
        BankFileContentException invalid = null;
        try {
            parsed = parser.parse(claimed.name(), content);
        } catch (BankFileContentException contentFailure) {
            invalid = contentFailure;
        }
        lifecycle.recordFileContent(runId, sha256,
            (parsed != null ? parsed.format() : invalid.format()).name(),
            parsed != null ? Integer.valueOf(parsed.expectedRecordCount()) : null);

        Outcome outcome = new Outcome(sha256, parsed == null ? null : parsed.expectedRecordCount());
        List<UUID> sameContent = runs.findImportedFileRuns(legalEntity.id(), properties.sourceSystem(), sha256, runId);
        if (!sameContent.isEmpty()) {
            return outcome.skipped("same SHA-256 as run " + sameContent.getFirst());
        }
        if (runs.existsOtherFileNamed(legalEntity.id(), properties.sourceSystem(), claimed.name(), sha256, runId)) {
            return outcome.stop(ImportFailure.Stage.VALIDATE, BankFileFailureCategory.FILE_NAME_REUSED.name(),
                "a different file already imported under this name", null);
        }
        if (invalid != null) {
            return outcome.stop(ImportFailure.Stage.VALIDATE, invalid.category().name(), invalid.getMessage(),
                invalid.lineNumber());
        }
        return importLines(runId, parsed, outcome);
    }

    private Outcome importLines(UUID runId, ParsedBankFile parsed, Outcome outcome) {
        List<SourceLine> lines = parsed.lines();
        int chunkSize = properties.chunkSize();
        int chunkIndex = 0;
        try {
            for (int from = 0; from < lines.size(); from += chunkSize, chunkIndex++) {
                int to = Math.min(lines.size(), from + chunkSize);
                outcome.add(processor.commitChunk(runId, lines.subList(from, to), chunkIndex, to < lines.size()));
            }
        } catch (RuntimeException failure) {
            log.error("Import run {} internal failure trace:\n{}", runId, ImportFailureDescription.trace(failure));
            return outcome.stop(ImportFailure.Stage.SAVE, BankFileFailureCategory.INTERNAL_FAILURE.name(),
                ImportFailureDescription.summary(failure) + " (chunk " + (chunkIndex + 1) + ")", null);
        }
        return outcome;
    }

    private ImportRunSummary complete(UUID runId, String fileName, Instant startedAt, Outcome outcome) {
        ImportRunStatus status = outcome.status();
        lifecycle.complete(runId, status, outcome.failure, outcome.evidence(startedAt, clock.instant(), fileName));
        switch (status) {
            case SUCCEEDED -> succeededCounter.increment();
            case PARTIALLY_SUCCESSFUL -> partiallySuccessfulCounter.increment();
            case SKIPPED -> duplicateCounter.increment();
            default -> failedCounter.increment();
        }
        if (status == ImportRunStatus.SKIPPED) {
            log.info("Import run {} skipped {}: the same content already imported", runId, fileName);
        } else if (outcome.failure != null) {
            log.error("IMPORT ALERT: run {} {} {}. Failure: {} while {}{}: {}", runId, status,
                fileName == null ? "before any file was read" : "for file " + fileName,
                outcome.failure.category(), stageInWords(outcome.failure.stage(), fileName != null),
                outcome.failure.lineNumber() == null ? "" : " at line " + outcome.failure.lineNumber(),
                outcome.failure.detail());
        } else {
            log.info("Import run {} completed {} as {}", runId, fileName, status);
        }
        return new ImportRunSummary(runId, status, outcome.processed, outcome.accepted, outcome.rejected, null);
    }

    /**
     * Moves a finished run's file to where its run says it belongs. If the store fails here the file
     * stays in {@code processing/}, and the next run's recovery files it away.
     */
    private void fileAway(UUID runId, BankFile claimed) {
        ImportRun run = runs.findById(runId).orElseThrow(() -> new IllegalStateException("import run is not known"));
        try {
            fileAway(run, claimed);
        } catch (BankFileSourceException unmoved) {
            log.error("IMPORT ALERT: run {} finished but its file could not be moved ({}); the next run moves it",
                runId, unmoved.category());
        }
    }

    private void fileAway(ImportRun run, BankFile claimed) {
        LocalDate day = LocalDate.ofInstant(run.completedAt() == null ? clock.instant() : run.completedAt(),
            ZoneOffset.UTC);
        if (run.status() == ImportRunStatus.SKIPPED) {
            store.finish(claimed, BankFileStore.Destination.PROCESSED, day, result(run));
            return;
        }
        ImportFailure failure = run.failure().orElse(null);
        if (failure == null && run.status() != ImportRunStatus.FAILED) {
            store.finish(claimed, BankFileStore.Destination.PROCESSED, day, null);
            return;
        }
        if (failure != null && isTransient(failure)) {
            String sha256 = run.file().map(ImportRun.FileDetails::sha256).orElse(null);
            long attempts = runs.countStoppedAttempts(run.legalEntityId(), run.sourceSystem(), claimed.name(), sha256);
            if (attempts < properties.maxAttempts()) {
                log.info("Import run {} returned its file to the inbox to try again (attempt {} of {})",
                    run.runId(), attempts, properties.maxAttempts());
                store.returnToInbox(claimed);
                return;
            }
            log.error("IMPORT ALERT: file of run {} stopped {} times and is moved to failed/", run.runId(), attempts);
        }
        store.finish(claimed, BankFileStore.Destination.FAILED, day, result(run));
    }

    /** Reading, saving, an internal error and an interruption may pass; a file's content will not change. */
    static boolean isTransient(ImportFailure failure) {
        return failure.stage() == ImportFailure.Stage.FETCH || failure.stage() == ImportFailure.Stage.SAVE
            || BankFileFailureCategory.INTERNAL_FAILURE.name().equals(failure.category())
            || BankFileFailureCategory.INTERRUPTED.name().equals(failure.category());
    }

    /**
     * Reconciles {@code processing/} and running runs with the import runs, as only a dead runner can
     * leave them while this one holds the lock.
     */
    private void recover() {
        for (ClaimedBankFile claimed : store.inProcessing()) {
            ImportRun run = claimed.runId() == null ? null : runs.findById(claimed.runId()).orElse(null);
            if (run == null) {
                log.warn("A file in processing/ has no import run; it is returned to the inbox");
                store.returnToInbox(claimed.file());
                continue;
            }
            if (run.status() == ImportRunStatus.RUNNING) {
                run = interrupt(run);
            }
            fileAway(run, claimed.file());
        }
        for (ImportRun running : runs.findByLegalEntityIdAndSourceSystemAndStatus(legalEntity.id(),
            properties.sourceSystem(), ImportRunStatus.RUNNING)) {
            interrupt(running);
        }
    }

    private ImportRun interrupt(ImportRun run) {
        ImportFailure failure = ImportFailure.ofFile(ImportFailure.Stage.SAVE,
            BankFileFailureCategory.INTERRUPTED.name(), "the run's runner stopped before it finished", null);
        String fileName = run.file().map(ImportRun.FileDetails::name).orElse(null);
        lifecycle.complete(run.runId(), ImportRunStatus.FAILED, failure, new CompletionEvidence(run.startedAt(),
            clock.instant(), run.processedCount(), run.acceptedCount(), run.rejectedCount(), Set.of(), fileName,
            run.file().map(ImportRun.FileDetails::sha256).orElse(null),
            run.file().map(ImportRun.FileDetails::expectedRecordCount).orElse(null), null, null));
        failedCounter.increment();
        log.error("IMPORT ALERT: run {} FAILED. Failure: INTERRUPTED; its runner stopped before it finished",
            run.runId());
        return runs.findById(run.runId()).orElseThrow(() -> new IllegalStateException("import run is not known"));
    }

    /** A listing or recovery the store refused: one failed run with no file, so the outage is on record. */
    private ImportRunSummary recordUnreachable(BankFileSourceException unreachable) {
        Instant startedAt = clock.instant();
        UUID runId = lifecycle.start(properties.sourceSystem(), legalEntity.id(), null, startedAt);
        return complete(runId, null, startedAt, Outcome.stopped(ImportFailure.Stage.FETCH,
            unreachable.category().name(), unreachable.getMessage(), null));
    }

    /** What the bank sees beside a failed or skipped file: the run, its outcome and counts, no record data. */
    private byte[] result(ImportRun run) {
        ImportFailure failure = run.failure().orElse(null);
        return json.write(new BankFileResult(run.runId(), run.status().name(),
            failure == null ? null : failure.category(), failure == null ? null : failure.detail(),
            run.processedCount(), run.acceptedCount(), run.rejectedCount(),
            run.file().map(ImportRun.FileDetails::expectedRecordCount).orElse(null)))
            .getBytes(StandardCharsets.UTF_8);
    }

    record BankFileResult(UUID runId, String status, String category, String detail, int processedCount,
        int acceptedCount, int rejectedCount, Integer expectedRecordCount) {
    }

    private static String stageInWords(ImportFailure.Stage stage, boolean withFile) {
        return switch (stage) {
            case FETCH -> withFile ? "reading the file" : "listing the file store";
            case VALIDATE -> "checking the file";
            case SAVE -> "saving";
        };
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("SHA-256 is not available", missing);
        }
    }

    /** What happened to one file so far: counts, rejections by reason and line, and why it stopped. */
    private static final class Outcome {

        private final String sha256;
        private final Integer expectedRecordCount;
        private final Map<String, Integer> rejectionsByReason = new TreeMap<>();
        private final List<LineRejection> firstRejections = new ArrayList<>();
        private int processed;
        private int accepted;
        private int rejected;
        private ImportFailure failure;
        private boolean skipped;
        private boolean stopped;

        private Outcome(String sha256, Integer expectedRecordCount) {
            this.sha256 = sha256;
            this.expectedRecordCount = expectedRecordCount;
        }

        static Outcome stopped(ImportFailure.Stage stage, String category, String detail, Integer line) {
            return new Outcome(null, null).stop(stage, category, detail, line);
        }

        Outcome stop(ImportFailure.Stage stage, String category, String detail, Integer line) {
            this.failure = ImportFailure.ofFile(stage, category, detail, line);
            this.stopped = true;
            return this;
        }

        Outcome skipped(String detail) {
            this.failure = ImportFailure.ofFile(ImportFailure.Stage.VALIDATE,
                BankFileFailureCategory.DUPLICATE_FILE.name(), detail, null);
            this.skipped = true;
            return this;
        }

        void add(ImportPageProcessor.ChunkCommit chunk) {
            processed += chunk.processed();
            accepted += chunk.accepted();
            rejected += chunk.rejected();
            for (ImportPageProcessor.RejectedLine line : chunk.rejectedLines()) {
                rejectionsByReason.merge(line.reason(), 1, Integer::sum);
                if (firstRejections.size() < CompletionEvidence.MAX_LISTED_REJECTIONS) {
                    firstRejections.add(new LineRejection(line.lineNumber(), line.fieldName(), line.reason()));
                }
            }
        }

        ImportRunStatus status() {
            if (skipped) {
                return ImportRunStatus.SKIPPED;
            }
            return stopped
                ? ImportRunStatus.afterStoppingEarly(processed, rejected)
                : ImportRunStatus.afterReading(processed, rejected, false);
        }

        CompletionEvidence evidence(Instant startedAt, Instant completedAt, String fileName) {
            return new CompletionEvidence(startedAt, completedAt, processed, accepted, rejected,
                rejectionsByReason.keySet(), fileName, sha256, expectedRecordCount,
                fileName == null ? null : rejectionsByReason, fileName == null ? null : firstRejections);
        }
    }
}
