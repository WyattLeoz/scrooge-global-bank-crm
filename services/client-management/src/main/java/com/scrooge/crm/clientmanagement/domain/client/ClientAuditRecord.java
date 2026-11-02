package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One client audit event with its decrypted field changes, for an Admin. */
public record ClientAuditRecord(
    UUID eventId,
    AuditAction operation,
    List<FieldChange> changes,
    String actorId,
    UUID clientId,
    Instant occurredAt
) {

    public ClientAuditRecord {
        changes = List.copyOf(changes);
    }
}
