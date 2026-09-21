package com.scrooge.crm.usermanagement.domain.audit;

import java.time.Instant;
import java.util.UUID;

/** Transport-independent values submitted for canonical audit ingestion. */
public record AuditIngestionCommand(
        int schemaVersion,
        UUID eventId,
        String idempotencyKey,
        String legalEntityId,
        String correlationId,
        String actorId,
        UUID userId,
        UUID clientId,
        UUID accountId,
        String action,
        AuditOutcome outcome,
        String reasonCode,
        Instant occurredAt,
        String encryptedKeyId,
        byte[] encryptedCiphertext) {

    public AuditIngestionCommand {
        encryptedCiphertext = encryptedCiphertext == null ? null : encryptedCiphertext.clone();
    }

    @Override
    public byte[] encryptedCiphertext() {
        return encryptedCiphertext == null ? null : encryptedCiphertext.clone();
    }
}
