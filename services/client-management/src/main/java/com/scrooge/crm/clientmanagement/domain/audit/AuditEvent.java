package com.scrooge.crm.clientmanagement.domain.audit;

import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import java.time.Instant;
import java.util.UUID;

public record AuditEvent(
    UUID eventId,
    String deduplicationKey,
    String correlationId,
    String legalEntityId,
    String actorId,
    UUID clientId,
    AuditAction action,
    AuditOutcome outcome,
    Instant occurredAt,
    EncryptedPayload changeData
) {

    public AuditEvent {
        if (eventId == null || clientId == null || action == null || outcome == null
            || occurredAt == null || changeData == null) {
            throw new IllegalArgumentException("audit event fields are required");
        }
        requireText(deduplicationKey, "deduplication key");
        requireText(correlationId, "correlation ID");
        requireText(legalEntityId, "legal entity ID");
        requireText(actorId, "actor ID");
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
    }
}
