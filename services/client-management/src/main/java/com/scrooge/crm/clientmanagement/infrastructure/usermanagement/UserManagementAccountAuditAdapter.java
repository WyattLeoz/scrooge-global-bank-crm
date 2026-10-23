package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AuditDeliveryPort;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Delivers consolidated account audit intent through Client Management's existing User Management
 * audit identity. Account event names and resource identifiers remain stable while User Management
 * attributes newly produced events to their owning Client Management service.
 */
@Component
public class UserManagementAccountAuditAdapter implements AuditDeliveryPort<AccountAuditOutbox> {

    private static final int SCHEMA_VERSION = 1;

    private final RestClient restClient;

    public UserManagementAccountAuditAdapter(@Qualifier("userManagementRestClient") RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public void deliver(AccountAuditOutbox event, String legalEntityId) {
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
                event.action(),
                event.outcome(),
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
        String action,
        String outcome,
        Instant occurredAt
    ) {
    }
}
