package com.scrooge.crm.usermanagement.domain.audit;

import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Safe canonical audit projection. Payload and digest never cross the read boundary. {@code origin} says where an
 * action came from when the actor alone does not, such as {@code AI_PROPOSED}; null for most events. {@code details}
 * holds the non-personal facts some sources record with an action (numbers, true/false and short codes, such as the
 * lake's data version and row counts); empty for most events.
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
        String origin,
        Map<String, Object> details) {

    public AuditReadRecord {
        details = details == null || details.isEmpty() ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(details));
    }

    /** An event with no details: every source but the lake. */
    public AuditReadRecord(UUID eventId, AuditSourceService sourceService, String legalEntityId, String actorId,
            UUID userId, UUID clientId, UUID accountId, UUID transactionId, UUID caseId, String action,
            AuditOutcome outcome, String reasonCode, Instant occurredAt, String correlationId, String origin) {
        this(eventId, sourceService, legalEntityId, actorId, userId, clientId, accountId, transactionId, caseId,
                action, outcome, reasonCode, occurredAt, correlationId, origin, Map.of());
    }

    /** An event with no origin and no details: every source except Case Desk and the lake, and older events. */
    public AuditReadRecord(UUID eventId, AuditSourceService sourceService, String legalEntityId, String actorId,
            UUID userId, UUID clientId, UUID accountId, UUID transactionId, UUID caseId, String action,
            AuditOutcome outcome, String reasonCode, Instant occurredAt, String correlationId) {
        this(eventId, sourceService, legalEntityId, actorId, userId, clientId, accountId, transactionId, caseId,
                action, outcome, reasonCode, occurredAt, correlationId, null, Map.of());
    }

    public AuditReadRecord(UUID eventId, AuditSourceService sourceService, String legalEntityId,
            String actorId, UUID userId, UUID clientId, UUID accountId, String action,
            AuditOutcome outcome, String reasonCode, Instant occurredAt, String correlationId) {
        this(eventId, sourceService, legalEntityId, actorId, userId, clientId, accountId,
                null, null, action, outcome, reasonCode, occurredAt, correlationId, null, Map.of());
    }
}
