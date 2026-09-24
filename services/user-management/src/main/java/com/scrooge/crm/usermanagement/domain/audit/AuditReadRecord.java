package com.scrooge.crm.usermanagement.domain.audit;

import java.time.Instant;
import java.util.UUID;

/** Safe canonical audit projection. Payload and digest never cross the read boundary. */
public record AuditReadRecord(
        UUID eventId,
        AuditSourceService sourceService,
        String legalEntityId,
        String actorId,
        UUID userId,
        UUID clientId,
        UUID accountId,
        String action,
        AuditOutcome outcome,
        String reasonCode,
        Instant occurredAt,
        String correlationId) {
}
