package com.scrooge.crm.usermanagement.domain.audit;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe canonical audit projection. Payload and digest never cross the read boundary. {@code origin} says where an
 * action came from when the actor alone does not, such as {@code AI_PROPOSED}; null for most events.
 */
public record AuditReadRecord(
        UUID eventId,
        AuditSourceService sourceService,
        String legalEntityId,
        String actorId,
        UUID userId,
        UUID clientId,
        UUID accountId,
        UUID transactionId,
        UUID caseId,
        String action,
        AuditOutcome outcome,
        String reasonCode,
        Instant occurredAt,
        String correlationId,
        String origin) {

    /** An event with no origin: every source except Case Desk, and Case Desk events before it recorded one. */
    public AuditReadRecord(UUID eventId, AuditSourceService sourceService, String legalEntityId, String actorId,
            UUID userId, UUID clientId, UUID accountId, UUID transactionId, UUID caseId, String action,
            AuditOutcome outcome, String reasonCode, Instant occurredAt, String correlationId) {
        this(eventId, sourceService, legalEntityId, actorId, userId, clientId, accountId, transactionId, caseId,
                action, outcome, reasonCode, occurredAt, correlationId, null);
    }

    public AuditReadRecord(UUID eventId, AuditSourceService sourceService, String legalEntityId,
            String actorId, UUID userId, UUID clientId, UUID accountId, String action,
            AuditOutcome outcome, String reasonCode, Instant occurredAt, String correlationId) {
        this(eventId, sourceService, legalEntityId, actorId, userId, clientId, accountId,
                null, null, action, outcome, reasonCode, occurredAt, correlationId, null);
    }
}
