package com.scrooge.crm.usermanagement.infrastructure.client;

import tools.jackson.databind.ObjectMapper;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionPort;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionState;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionUnavailableException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Uses the real Client Management HTTP contract with local machine credentials. */
@Component
@Profile("local-test")
public class LocalClientTransitionAdapter implements ClientTransitionPort {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ObjectMapper json;
    private final URI base;
    private final URI tokenUri;
    private final String credentials;

    public LocalClientTransitionAdapter(ObjectMapper json,
            @Value("${crm.client-transition.base-url}") URI base,
            @Value("${crm.client-transition.token-url}") URI tokenUri,
            @Value("${crm.client-transition.client-id}") String clientId,
            @Value("${crm.client-transition.client-secret}") String secret) {
        this.json = json;
        this.base = base;
        this.tokenUri = tokenUri;
        this.credentials = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public ClientTransitionState blockAssignments(UUID transitionId, UUID agentUserId) {
        return call("POST", "/internal/v1/agent-assignment-transitions",
                Map.of("transitionId", transitionId, "agentUserId", agentUserId));
    }

    @Override
    public ClientTransitionState findTransition(UUID transitionId) {
        return call("GET", "/internal/v1/agent-assignment-transitions/" + transitionId, null);
    }

    @Override
    public void cancelTransition(UUID transitionId, UUID agentUserId) {
        call("DELETE", "/internal/v1/agent-assignment-transitions/" + transitionId,
                Map.of("agentUserId", agentUserId));
    }

    private ClientTransitionState call(String method, String path, Map<String, ?> body) {
        try {
            HttpRequest tokenRequest = HttpRequest.newBuilder(tokenUri)
                    .timeout(Duration.ofSeconds(2))
                    .header("Authorization", "Basic " + credentials)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials&scope=client-management%2Finternal.access"))
                    .build();
            HttpResponse<String> tokenResponse = http.send(tokenRequest, HttpResponse.BodyHandlers.ofString());
            if (tokenResponse.statusCode() != 200) {
                throw new ClientTransitionUnavailableException("CLIENT_TRANSITION_TOKEN_UNAVAILABLE");
            }
            String token = json.readTree(tokenResponse.body()).path("access_token").asText();
            if (token.isBlank()) {
                throw new ClientTransitionUnavailableException("CLIENT_TRANSITION_TOKEN_MISSING");
            }
            HttpRequest.BodyPublisher payload = body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
            HttpRequest request = HttpRequest.newBuilder(base.resolve(path))
                    .timeout(Duration.ofSeconds(3))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .method(method, payload).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ClientTransitionUnavailableException("CLIENT_TRANSITION_HTTP_" + response.statusCode());
            }
            return response.body().isBlank() ? null : json.readValue(response.body(), ClientTransitionState.class);
        } catch (ClientTransitionUnavailableException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new ClientTransitionUnavailableException("CLIENT_TRANSITION_UNAVAILABLE");
        }
    }
}
