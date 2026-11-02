package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.shared.SanitizedJson;
import java.time.Instant;
import java.util.Set;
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

    @Transactional
    public UUID start(String sourceSystem, String legalEntityId, String cursor, Instant startedAt) {
        ImportRun run = runs.save(new ImportRun(sourceSystem, legalEntityId, cursor, startedAt));
        audits.recordRunStarted(run.runId(), "import:" + run.runId(), startedAt,
            json.write(new StartEvidence(startedAt)));
        return run.runId();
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

    public record CompletionEvidence(Instant startedAt, Instant completedAt, int processedCount,
        int acceptedCount, int rejectedCount, Set<String> rejectionCategories) {
        public CompletionEvidence {
            rejectionCategories = Set.copyOf(rejectionCategories);
        }
    }
}
