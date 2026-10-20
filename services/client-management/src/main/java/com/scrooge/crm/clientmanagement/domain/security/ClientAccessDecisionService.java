package com.scrooge.crm.clientmanagement.domain.security;

import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClientAccessDecisionService {

    private final ClientRepository clients;
    private final Clock clock;

    public ClientAccessDecisionService(ClientRepository clients, Clock clock) {
        this.clients = clients;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ClientAccessDecision decide(
        UUID clientId,
        String requestingActorId,
        String legalEntityId,
        ClientAccessAction action
    ) {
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

        Instant checkedAt = clock.instant();
        return clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            legalEntityId,
            requestingActorId,
            clientId,
            ClientLifecycle.DELETED
        )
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
