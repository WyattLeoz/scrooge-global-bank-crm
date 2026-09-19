package com.scrooge.crm.clientmanagement.domain;

import java.time.Instant;
import java.util.UUID;

public record ClientActivitySummary(
    UUID eventId,
    UUID clientId,
    String actorId,
    AuditAction action,
    AuditOutcome outcome,
    Instant occurredAt,
    String correlationId
) {

    public ClientActivitySummary {
        if (eventId == null || clientId == null || action == null || outcome == null
            || occurredAt == null || actorId == null || actorId.isBlank()) {
            throw new IllegalArgumentException("client activity summary fields are required");
        }
    }
}
