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
    private static final String PARTIALLY_SUCCESSFUL = "PARTIALLY_SUCCESSFUL";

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
                canonicalOutcome(event.outcome()),
                canonicalReason(event.outcome(), event.reasonCategory()),
                event.occurredAt(),
                event.sanitizedPayload()
            )
        );
    }

    /**
     * Maps a local import outcome onto the shared audit vocabulary ({@code SUCCEEDED},
     * {@code DENIED}, {@code FAILED}, {@code PARTIALLY_SUCCESSFUL}). A partially successful run keeps
     * its own outcome. A skipped duplicate bank file is {@code SUCCEEDED} with its reason
     * ({@code DUPLICATE_FILE}): the run did what it should and nothing failed.
     */
    public static String canonicalOutcome(String outcome) {
        return switch (outcome) {
            case "SUCCEEDED", "SKIPPED" -> "SUCCEEDED";
            case "DENIED" -> "DENIED";
            case PARTIALLY_SUCCESSFUL -> PARTIALLY_SUCCESSFUL;
            default -> "FAILED";
        };
    }

    public static String canonicalReason(String outcome, String reasonCategory) {
        if ("SKIPPED".equals(outcome) && reasonCategory == null) {
            return "SKIPPED";
        }
        return reasonCategory;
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
