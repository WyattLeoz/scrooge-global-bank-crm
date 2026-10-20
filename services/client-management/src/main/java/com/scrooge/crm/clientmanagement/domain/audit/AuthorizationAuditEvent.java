package com.scrooge.crm.clientmanagement.domain.audit;

import java.time.Instant;
import java.util.UUID;

public record AuthorizationAuditEvent(
    UUID eventId,
    String deduplicationKey,
    String correlationId,
    String legalEntityId,
    String actorReference,
    AuthorizationAuditOutcome outcome,
    String reason,
    Instant occurredAt
) {

    public AuthorizationAuditEvent {
        if (eventId == null || outcome == null || occurredAt == null) {
            throw new IllegalArgumentException("Authorization audit event fields are required");
        }
        requireText(deduplicationKey, "deduplication key");
        requireText(correlationId, "correlation ID");
        requireText(legalEntityId, "legal entity ID");
        requireText(actorReference, "actor reference");
        requireText(reason, "reason");
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
    }
}
