package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Safe canonical event; deliberately excludes every payload and the content digest. */
public record AuditEventResponse(
        UUID eventId,
        String sourceService,
        String legalEntityId,
        String actorId,
        UUID userId,
        UUID clientId,
        UUID accountId,
        UUID transactionId,
        UUID caseId,
        String action,
        String outcome,
        String reasonCode,
        Instant occurredAt,
        String correlationId,
        String origin,
        Map<String, Object> details) {

    public static AuditEventResponse from(AuditReadRecord event) {
        return new AuditEventResponse(event.eventId(), event.sourceService().name(), event.legalEntityId(),
                event.actorId(), event.userId(), event.clientId(), event.accountId(), event.transactionId(),
                event.caseId(), event.action(),
                event.outcome().name(), event.reasonCode(), event.occurredAt(), event.correlationId(), event.origin(),
                event.details());
    }
}
