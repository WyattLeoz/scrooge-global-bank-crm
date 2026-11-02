package com.scrooge.crm.clientmanagement.domain.audit;

import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records sanitized import audit intent durably before the caller returns. Import lifecycle and
 * cursor reset/rewind evidence is captured here; the stored record carries no token, secret,
 * amount, description, or raw source payload.
 */
@Service
public class ImportAuditRecorder {

    private final ImportAuditOutboxRepository importAudits;
    private final LegalEntityContext legalEntity;
    private final Clock clock;

    public ImportAuditRecorder(ImportAuditOutboxRepository importAudits, LegalEntityContext legalEntity, Clock clock) {
        this.importAudits = importAudits;
        this.legalEntity = legalEntity;
        this.clock = clock;
    }

    /** Records the immutable beginning of an import run. */
    @Transactional
    public UUID recordRunStarted(UUID runId, String correlationId, Instant startedAt,
        String sanitizedPayload) {
        return record(new ImportAuditOutbox(UUID.randomUUID(), "import-run:" + runId + ":started",
            correlationId, "SYSTEM", runId, ImportAuditAction.TRANSACTION_IMPORT_STARTED,
            ImportAuditOutcome.SUCCEEDED, null, clock.instant(), sanitizedPayload));
    }

    /** Records the immutable terminal evidence of an import run. */
    @Transactional
    public UUID recordRunOutcome(UUID runId, String correlationId, ImportRunStatus status,
        String reasonCategory, String sanitizedPayload) {
        return record(new ImportAuditOutbox(UUID.randomUUID(), "import-run:" + runId + ":completed",
            correlationId, "SYSTEM", runId, ImportAuditAction.TRANSACTION_IMPORT_COMPLETED,
            toOutcome(status), reasonCategory, clock.instant(), sanitizedPayload));
    }

    /** Records an accepted or rejected cursor reset/rewind operation, always with its reason. */
    @Transactional
    public UUID recordCursorReset(String operationId, String correlationId, String actorId,
        ImportAuditOutcome outcome, String reasonCategory, String sanitizedPayload) {
        return record(new ImportAuditOutbox(UUID.randomUUID(), operationId, correlationId, actorId, null,
            ImportAuditAction.TRANSACTION_IMPORT_CURSOR_RESET, outcome, reasonCategory, clock.instant(),
            sanitizedPayload));
    }

    private UUID record(ImportAuditOutbox event) {
        return importAudits.save(event).eventId();
    }

    private static ImportAuditOutcome toOutcome(ImportRunStatus status) {
        return switch (status) {
            case SUCCEEDED -> ImportAuditOutcome.SUCCEEDED;
            case PARTIALLY_SUCCESSFUL -> ImportAuditOutcome.PARTIALLY_SUCCESSFUL;
            case SKIPPED -> ImportAuditOutcome.SKIPPED;
            case FAILED, RUNNING -> ImportAuditOutcome.FAILED;
        };
    }
}
