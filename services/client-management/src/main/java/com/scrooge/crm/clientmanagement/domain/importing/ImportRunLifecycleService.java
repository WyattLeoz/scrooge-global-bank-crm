package com.scrooge.crm.clientmanagement.domain.importing;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.shared.SanitizedJson;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Commits each import-run state transition and its immutable audit evidence atomically. */
@Service
public class ImportRunLifecycleService {
    private final ImportRunRepository runs;
    private final ImportAuditRecorder audits;
    private final SanitizedJson json;

    public ImportRunLifecycleService(ImportRunRepository runs, ImportAuditRecorder audits,
        SanitizedJson json) {
        this.runs = runs;
        this.audits = audits;
        this.json = json;
    }

    /** Starts a run with no file, for a file store that could not be listed. */
    @Transactional
    public UUID start(String sourceSystem, String legalEntityId, Instant startedAt) {
        ImportRun run = runs.save(new ImportRun(sourceSystem, legalEntityId, startedAt));
        audits.recordRunStarted(run.runId(), "import:" + run.runId(), startedAt,
            json.write(new StartEvidence(startedAt)));
        return run.runId();
    }

    /**
     * Starts the run that imports one bank file. The start audit names the file and its listed size;
     * its SHA-256 is not known until the file is read, so it is recorded on the run and in the
     * completion audit instead.
     */
    @Transactional
    public UUID startFile(String sourceSystem, String legalEntityId, String fileName, String objectKey,
        long sizeBytes, Instant startedAt) {
        ImportRun run = runs.save(ImportRun.startFile(sourceSystem, legalEntityId, fileName, objectKey,
            sizeBytes, startedAt));
        audits.recordRunStarted(run.runId(), "import:" + run.runId(), startedAt,
            json.write(new FileStartEvidence(startedAt, fileName, sizeBytes)));
        return run.runId();
    }

    /** Records what reading a bank file found, so retries and duplicates can be matched by content. */
    @Transactional
    public void recordFileContent(UUID runId, String sha256, String format, Integer expectedRecordCount) {
        ImportRun run = runs.findById(runId)
            .orElseThrow(() -> new IllegalStateException("import run is not known"));
        run.recordFileContent(sha256, format, expectedRecordCount);
        runs.save(run);
    }

    @Transactional
    public void complete(UUID runId, ImportRunStatus status, ImportFailure failure,
        CompletionEvidence evidence) {
        ImportRun run = runs.findById(runId)
            .orElseThrow(() -> new IllegalStateException("import run is not known"));
        run.complete(status, evidence.completedAt());
        if (failure != null) {
            run.recordFailure(failure);
        }
        runs.save(run);
        audits.recordRunOutcome(runId, "import:" + runId, status,
            failure == null ? null : failure.category(), json.write(evidence));
    }

    public record StartEvidence(Instant startedAt) { }

    public record FileStartEvidence(Instant startedAt, String fileName, long sizeBytes) { }

    /**
     * The completion audit's evidence. A bank file run also carries the file's name and SHA-256, the
     * trailer's record count, rejection counts by reason, and its first rejected lines as line, field
     * and reason, never a value. Rejections themselves are purged after 30 days; this evidence is
     * kept. Fields that do not apply are left out.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CompletionEvidence(Instant startedAt, Instant completedAt, int processedCount,
        int acceptedCount, int rejectedCount, Set<String> rejectionCategories, String fileName,
        String sha256, Integer expectedRecordCount, Map<String, Integer> rejectionsByReason,
        List<LineRejection> firstRejections) {

        /** How many rejected lines the completion audit lists. */
        public static final int MAX_LISTED_REJECTIONS = 100;

        public CompletionEvidence {
            rejectionCategories = Set.copyOf(rejectionCategories);
            rejectionsByReason = rejectionsByReason == null ? null
                : Collections.unmodifiableSortedMap(new TreeMap<>(rejectionsByReason));
            firstRejections = firstRejections == null ? null
                : List.copyOf(firstRejections.subList(0, Math.min(firstRejections.size(), MAX_LISTED_REJECTIONS)));
        }

        public CompletionEvidence(Instant startedAt, Instant completedAt, int processedCount,
            int acceptedCount, int rejectedCount, Set<String> rejectionCategories) {
            this(startedAt, completedAt, processedCount, acceptedCount, rejectedCount, rejectionCategories,
                null, null, null, null, null);
        }
    }

    /** One rejected bank file line in the completion audit: no record key and no value. */
    public record LineRejection(int line, String field, String reason) { }
}
