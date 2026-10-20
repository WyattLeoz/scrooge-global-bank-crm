package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** Canonical cross-service audit request. Source service is derived from authentication. */
public record IngestAuditEventRequest(
        @Min(1) @Max(1) int schemaVersion,
        @NotNull UUID eventId,
        @NotBlank @Size(max = 128) String idempotencyKey,
        @NotBlank @Size(max = 64) String legalEntityId,
        @NotBlank @Size(max = 128) String correlationId,
        @NotBlank @Size(max = 128) String actorId,
        UUID userId,
        UUID clientId,
        UUID accountId,
        UUID transactionId,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{2,79}") String action,
        @NotNull AuditOutcome outcome,
        @Pattern(regexp = "[A-Z][A-Z0-9_]{1,79}") String reasonCode,
        @NotNull Instant occurredAt,
        @Valid EncryptedAuditPayloadRequest encryptedPayload,
        @Size(max = 4096) String sanitizedPayload) {

    public IngestAuditEventRequest(int schemaVersion, UUID eventId, String idempotencyKey,
            String legalEntityId, String correlationId, String actorId, UUID userId, UUID clientId,
            UUID accountId, UUID transactionId, String action, AuditOutcome outcome, String reasonCode,
            Instant occurredAt, EncryptedAuditPayloadRequest encryptedPayload) {
        this(schemaVersion, eventId, idempotencyKey, legalEntityId, correlationId, actorId, userId,
                clientId, accountId, transactionId, action, outcome, reasonCode, occurredAt,
                encryptedPayload, null);
    }
}
