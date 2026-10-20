package com.scrooge.crm.clientmanagement.domain.security;

import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import java.time.Instant;
import java.util.UUID;

/**
 * Local account-facing authorization policy. Replaces the Account Management → Client Management
 * {@code POST /internal/v1/client-access-decisions} call: an account operation is allowed only when
 * the caller's legal entity matches, the client is not soft-deleted, and the caller is either its
 * owning Agent or an administrator performing a read.
 * Absent, cross-entity, and cross-owner clients are indistinguishable (reason {@code CLIENT_UNAVAILABLE}).
 */
public final class ClientAccountAccessEvaluator {

    private ClientAccountAccessEvaluator() {
    }

    public static ClientAccessDecision evaluate(
        ClientRepository clients,
        UUID clientId,
        String requestingActorId,
        String legalEntityId,
        ClientAccessAction action,
        Instant checkedAt
    ) {
        return evaluate(clients, clientId, requestingActorId, legalEntityId, UserRole.AGENT, action, checkedAt);
    }

    public static ClientAccessDecision evaluate(ClientRepository clients, UUID clientId,
        String requestingActorId, String legalEntityId, UserRole role, ClientAccessAction action, Instant checkedAt) {
        if (clientId == null) {
            throw new IllegalArgumentException("clientId is required");
        }
        if (requestingActorId == null || requestingActorId.isBlank()) {
            throw new IllegalArgumentException("requestingActorId is required");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legalEntityId is required");
        }
        if (action == null) {
            throw new IllegalArgumentException("action is required");
        }

        boolean administratorRead = (role == UserRole.ADMIN || role == UserRole.ROOT_ADMIN)
            && action.isReadOnly();
        if (role != UserRole.AGENT && !administratorRead) {
            return ClientAccessDecision.denied(clientId, legalEntityId, action, "CLIENT_UNAVAILABLE", checkedAt);
        }
        return (administratorRead
            ? clients.findByLegalEntityIdAndClientIdAndLifecycleNot(legalEntityId, clientId, ClientLifecycle.DELETED)
            : clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
                legalEntityId, requestingActorId, clientId, ClientLifecycle.DELETED))
            .map(client -> ClientAccessDecision.allowed(clientId, legalEntityId, action, checkedAt))
            .orElseGet(() -> ClientAccessDecision.denied(
                clientId,
                legalEntityId,
                action,
                "CLIENT_UNAVAILABLE",
                checkedAt
            ));
    }
}
