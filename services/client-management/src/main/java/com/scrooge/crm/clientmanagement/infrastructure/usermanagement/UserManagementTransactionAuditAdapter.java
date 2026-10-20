package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutbox;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Delivers transaction read audit intent through Client Management's existing User Management audit
 * identity. The envelope carries only the actor, action, outcome, identifiers, correlation ID,
 * legal-entity deployment identity, reason category, and instant. Amounts, descriptions, secrets,
 * and raw source payloads are never included.
 */
@Component
public class UserManagementTransactionAuditAdapter implements TransactionReadAuditDeliveryPort {

    private static final int SCHEMA_VERSION = 1;

    private final RestClient restClient;

    public UserManagementTransactionAuditAdapter(@Qualifier("userManagementRestClient") RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public void deliver(TransactionReadAuditOutbox event, String legalEntityId) {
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
                event.clientId(),
                event.accountId(),
                event.transactionId(),
                event.action().name(),
                event.outcome().name(),
                event.reasonCategory(),
                event.occurredAt()
            )
        );
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record IngestRequest(
        int schemaVersion,
        UUID eventId,
        String idempotencyKey,
        String legalEntityId,
        String correlationId,
        String actorId,
        UUID clientId,
        UUID accountId,
        UUID transactionId,
        String action,
        String outcome,
        String reasonCode,
        Instant occurredAt
    ) {
    }
}
