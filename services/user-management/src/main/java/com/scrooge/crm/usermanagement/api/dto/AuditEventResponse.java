package com.scrooge.crm.usermanagement.api.dto;
import com.scrooge.crm.usermanagement.domain.AuditEvent;
import java.time.Instant;
import java.util.UUID;
/** Sanitized final audit record; deliberately omits payload and delivery state. */
public record AuditEventResponse(UUID eventId, UUID actorUserId, UUID targetUserId, String action, String outcome, Instant occurredAt, String correlationId) {
 public static AuditEventResponse from(AuditEvent e) { return new AuditEventResponse(e.eventId(), e.actorUserId(), e.targetUserId(), e.action().name(), e.outcome().name(), e.occurredAt(), e.correlationId().value()); }
}
