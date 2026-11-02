package com.scrooge.crm.engagementoutreach.infrastructure.clientmanagement;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessPort;
import com.scrooge.crm.engagementoutreach.domain.access.ClientAction;
import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessUnavailableException;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.DependencyFailure;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResiliencePolicy;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResilientCall;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Asks Client Management whether the caller may act on a client, on every request:
 * {@code POST /internal/v1/client-access-decisions} with the action {@code RECORD_OUTREACH} for a
 * write or {@code READ_OUTREACH_HISTORY} for a history read. Only a positive answer that echoes
 * the client, the legal entity and the action counts. Same timeouts as authorization, bulkhead of
 * 20, fails closed.
 */
public final class ClientManagementAccessAdapter implements ClientAccessPort {

    private final RestClient client;
    private final ResilientCall guard;
    private final String legalEntityId;

    public ClientManagementAccessAdapter(IntegrationClients clients) {
        this(clients, ResiliencePolicy.clientManagementAccess());
    }

    ClientManagementAccessAdapter(IntegrationClients clients, ResiliencePolicy policy) {
        this.client = clients.clientManagement(policy);
        this.guard = new ResilientCall(policy);
        this.legalEntityId = clients.properties().legalEntityId();
    }

    @Override
    public boolean allows(String callerId, UUID clientId, ClientAction action) {
        try {
            return guard.call(() -> decide(callerId, clientId, action.name()));
        } catch (DependencyFailure e) {
            throw new ClientAccessUnavailableException("Client Management access decision unavailable", e);
        }
    }

    private boolean decide(String callerId, UUID clientId, String action) {
        DecisionResponse response;
        try {
            response = client.post()
                    .uri("/internal/v1/client-access-decisions")
                    .attributes(clientRegistrationId(IntegrationClients.CLIENT_ACCESS))
                    .attributes(principal(IntegrationClients.MACHINE_PRINCIPAL))
                    .body(new DecisionRequest(clientId, callerId, legalEntityId, action))
                    .retrieve()
                    .body(DecisionResponse.class);
        } catch (RestClientException | OAuth2AuthorizationException e) {
            throw new DependencyFailure("client-access-decisions failed", e);
        }
        if (response == null) {
            throw new DependencyFailure("client-access-decisions returned no body");
        }
        return response.allowed() && clientId.equals(response.clientId())
                && legalEntityId.equals(response.legalEntityId()) && action.equals(response.action())
                && response.checkedAt() != null;
    }

    private record DecisionRequest(UUID clientId, String requestingActorId, String legalEntityId, String action) {
    }

    private record DecisionResponse(boolean allowed, UUID clientId, String legalEntityId, String action, String reason,
            Instant checkedAt) {
    }
}
