package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.scrooge.crm.clientmanagement.domain.audit.AuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutbox;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Delivers import audit intent through Client Management's existing User Management audit identity.
 * The envelope carries only the actor, action, outcome, run correlation, reason category, and
 * instant. OAuth tokens, secrets, amounts, descriptions, and raw source payloads are never included.
 */
@Component
public class UserManagementImportAuditAdapter implements AuditDeliveryPort<ImportAuditOutbox> {

    private static final int SCHEMA_VERSION = 1;

    private final RestClient restClient;

    public UserManagementImportAuditAdapter(@Qualifier("userManagementRestClient") RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public void deliver(ImportAuditOutbox event, String legalEntityId) {
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legal entity ID is required");
        }
        UserManagementAuditAdapter.postCanonicalEvent(
            restClient,
            UserManagementAuditAdapter.CLIENT_REGISTRATION_ID,
            UserManagementAuditAdapter.MACHINE_PRINCIPAL,
            new IngestRequest(
                SCHEMA_VERSION,
                event.eventId(),
                event.operationId(),
                legalEntityId,
                event.correlationId(),
                event.actorId(),
                event.action().name(),
                canonicalOutcome(event),
                canonicalReason(event),
                event.occurredAt(),
                event.sanitizedPayload()
            )
        );
    }

    /**
     * The shared audit owner keeps a closed {@code SUCCEEDED}/{@code DENIED}/{@code FAILED}
     * vocabulary. A partially successful run is delivered as {@code FAILED} with a distinct reason
     * so no information is lost while the owner's contract is respected.
     */
    private static String canonicalOutcome(ImportAuditOutbox event) {
        return switch (event.outcome()) {
            case "SUCCEEDED" -> "SUCCEEDED";
            case "DENIED" -> "DENIED";
            default -> "FAILED";
        };
    }

    private static String canonicalReason(ImportAuditOutbox event) {
        if ("PARTIALLY_SUCCESSFUL".equals(event.outcome())) {
            return "PARTIALLY_SUCCESSFUL";
        }
        return event.reasonCategory();
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record IngestRequest(
        int schemaVersion,
        UUID eventId,
        String idempotencyKey,
        String legalEntityId,
        String correlationId,
        String actorId,
        String action,
        String outcome,
        String reasonCode,
        Instant occurredAt,
        String sanitizedPayload
    ) {
    }
}
