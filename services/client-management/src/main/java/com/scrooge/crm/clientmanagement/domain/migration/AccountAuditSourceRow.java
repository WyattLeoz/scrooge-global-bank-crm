package com.scrooge.crm.clientmanagement.domain.migration;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * One durable audit-delivery row read from the retired Account Management {@code audit_outbox}. The
 * {@code event_id}, content, and delivery state are preserved so undelivered intent survives the
 * cutover exactly as it was committed.
 */
public record AccountAuditSourceRow(
    UUID eventId,
    String operationId,
    String correlationId,
    String actorId,
    UUID clientId,
    UUID accountId,
    String action,
    String outcome,
    Instant occurredAt,
    Instant deliveredAt,
    int attempts,
    AccountAuditDeliveryStatus deliveryStatus,
    Instant nextAttemptAt,
    String lastErrorCategory,
    Instant failedAt,
    int redriveCount
) {
}
