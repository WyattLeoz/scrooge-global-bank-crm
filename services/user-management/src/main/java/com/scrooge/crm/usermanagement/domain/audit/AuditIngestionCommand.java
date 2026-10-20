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
        UUID transactionId,
        String action,
        AuditOutcome outcome,
        String reasonCode,
        Instant occurredAt,
        String encryptedKeyId,
        byte[] encryptedCiphertext,
        String sanitizedPayload) {

    public AuditIngestionCommand {
        encryptedCiphertext = encryptedCiphertext == null ? null : encryptedCiphertext.clone();
    }

    public AuditIngestionCommand(int schemaVersion, UUID eventId, String idempotencyKey,
            String legalEntityId, String correlationId, String actorId, UUID userId, UUID clientId,
            UUID accountId, UUID transactionId, String action, AuditOutcome outcome, String reasonCode,
            Instant occurredAt, String encryptedKeyId, byte[] encryptedCiphertext) {
        this(schemaVersion, eventId, idempotencyKey, legalEntityId, correlationId, actorId, userId,
                clientId, accountId, transactionId, action, outcome, reasonCode, occurredAt,
                encryptedKeyId, encryptedCiphertext, null);
    }

    @Override
    public byte[] encryptedCiphertext() {
        return encryptedCiphertext == null ? null : encryptedCiphertext.clone();
    }
}
