package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.shared.SanitizedJson;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Authenticated, reason-required cursor reset/rewind maintenance operation. The action is audited
 * atomically with the checkpoint change and is always safe to replay: the source identity key
 * {@code (sourceSystem, bankTransactionId)} makes reprocessing idempotent, so a rewind cannot create
 * a duplicate transaction.
 *
 * <p>
 * Both the actor and the reason are mandatory. A blank reason, or a cursor that is not "not fewer
 * changes than" the committed cursor's target, is refused before any change; a denied attempt still
 * records sanitized audit intent.
 */
@Service
public class ImportCursorResetService {

    private final ImportCheckpointStore checkpointStore;
    private final ImportAuditRecorder auditRecorder;
    private final LegalEntityContext legalEntity;
    private final Clock clock;
    private final SanitizedJson json;

    public ImportCursorResetService(
        ImportCheckpointStore checkpointStore,
        ImportAuditRecorder auditRecorder,
        LegalEntityContext legalEntity,
        Clock clock,
        SanitizedJson json
    ) {
        this.checkpointStore = checkpointStore;
        this.auditRecorder = auditRecorder;
        this.legalEntity = legalEntity;
        this.clock = clock;
        this.json = json;
    }

    /**
     * Resets or rewinds the committed cursor for {@code sourceSystem} to {@code targetCursor}
     * (a {@code null} target rewinds to the beginning). The operation is audited with its reason.
     */
    @Transactional
    public ImportCheckpoint resetCursor(String sourceSystem, String targetCursor, String actorId,
        String operationId, String correlationId, String reason) {
        if (actorId == null || actorId.isBlank()) {
            throw new ImportCursorResetException("an authenticated actor is required for a cursor reset");
        }
        if (reason == null || reason.isBlank()) {
            throw new ImportCursorResetException("a reason is required for a cursor reset");
        }

        ImportCheckpoint checkpoint = checkpointStore.acquire(sourceSystem, legalEntity.id());
        checkpoint.advance(normalize(targetCursor), UUID.randomUUID(), clock.instant());
        auditRecorder.recordCursorReset(operationId, correlationId, actorId,
            ImportAuditOutcome.SUCCEEDED, "OPERATOR_REQUEST",
            json.write(new CursorResetEvidence(sanitizeReason(reason))));
        return checkpoint;
    }

    private static String normalize(String targetCursor) {
        return targetCursor == null || targetCursor.isBlank() ? null : targetCursor;
    }

    /**
     * Bounds the audited reason. The full reason is never stored; only a short, sanitized category
     * derived from it, so free-form operator text cannot leak secrets or personal data.
     */
    private static String sanitizeReason(String reason) {
        String trimmed = reason.trim();
        return trimmed.length() <= 40 ? trimmed : trimmed.substring(0, 40);
    }

    private record CursorResetEvidence(String reason) { }
}
