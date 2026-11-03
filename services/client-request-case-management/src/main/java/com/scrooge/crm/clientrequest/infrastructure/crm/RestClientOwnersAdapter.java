package com.scrooge.crm.clientrequest.infrastructure.crm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.clientrequest.domain.handover.ClientOwnersPort;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Reads each client's agent from Client Management with the caller's own bearer token, one client at a time, so Client
 * Management decides which clients the caller may see. A case entered by hand may name a client by something other than
 * its id; that one is not looked up.
 */
@Component
class RestClientOwnersAdapter implements ClientOwnersPort {

    private static final Pattern CLIENT_ID = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final RestClient http;
    private final String baseUrl;
    private final ClientManagementCredentials credentials;

    private final CircuitBreaker breaker;

    RestClientOwnersAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, CrmProperties properties,
                            ClientManagementCredentials credentials, CircuitBreakerRegistry breakers) {
        this.http = http;
        this.baseUrl = properties.clientManagementBaseUrl();
        this.credentials = credentials;
        this.breaker = breakers.circuitBreaker(CircuitBreakerConfiguration.CLIENT_MANAGEMENT);
    }

    @Override
    public Map<String, UUID> owners(Collection<String> clientIds) {
        var caller = credentials.forCaller().orElseThrow(() -> new Unavailable("No access token to read the clients with", null));
        Map<String, UUID> owners = new HashMap<>();
        for (String clientId : clientIds) {
            if (clientId == null || !CLIENT_ID.matcher(clientId).matches()) {
                continue;
            }
            Owner client;
            try {
                client = breaker.executeSupplier(() -> http.get().uri(baseUrl + "/api/v1/clients/{id}", clientId).headers(caller)
                    .header("X-CRM-User-Initiated", "true").retrieve().body(Owner.class));
            } catch (CallNotPermittedException e) {
                throw new Unavailable("Client Management could not be reached", e);
            } catch (RestClientResponseException e) {
                if (e.getStatusCode().value() == 404 || e.getStatusCode().value() == 403) {
                    continue;
                }
                throw new Unavailable("Client Management answered " + e.getStatusCode().value(), e);
            } catch (RestClientException e) {
                throw new Unavailable("Client Management could not be reached", e);
            }
            if (client != null && client.owningAgentId() != null) {
                owners.put(clientId, client.owningAgentId());
            }
        }
        return owners;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Owner(UUID owningAgentId) {
    }
}
