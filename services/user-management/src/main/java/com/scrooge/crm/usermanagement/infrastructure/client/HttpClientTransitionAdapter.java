package com.scrooge.crm.usermanagement.infrastructure.client;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransferRejectedException;
import org.springframework.web.client.HttpClientErrorException;

import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransferResult;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionPort;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionState;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Delegates the validated Root sign-in; redirects never receive its bearer token. */
@Component
public class HttpClientTransitionAdapter implements ClientTransitionPort, com.scrooge.crm.usermanagement.domain.clienttransition.CompletedPromotionReleasePort {
    private final RestClient client;
    private final Supplier<String> token;

    @Autowired
    public HttpClientTransitionAdapter(@Value("${crm.client-management.base-url:http://localhost:8080}") URI baseUrl) {
        if (baseUrl.getHost() == null || baseUrl.getUserInfo() != null || baseUrl.getQuery() != null
                || baseUrl.getFragment() != null || !("http".equals(baseUrl.getScheme()) || "https".equals(baseUrl.getScheme()))) {
            throw new IllegalArgumentException("Client Management base URL must be an HTTP(S) service URL");
        }
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.client = RestClient.builder().baseUrl(baseUrl.toString()).requestFactory(factory).build();
        this.token = () -> {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !(authentication.getCredentials() instanceof Jwt jwt)) throw unavailable();
            return jwt.getTokenValue();
        };
    }

    HttpClientTransitionAdapter(RestClient client, Supplier<String> token) {
        this.client = client;
        this.token = token;
    }

    @Override
    public ClientTransitionState blockAssignments(UUID transitionId, UUID agentUserId) {
        try {
            var response = client.post().uri("/internal/v1/promotion-transitions/{id}", transitionId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.get()).body(new BlockRequest(agentUserId))
                    .retrieve().body(State.class);
            if (response == null || !agentUserId.equals(response.agentUserId())) throw unavailable();
            return state(transitionId, response);
        } catch (RuntimeException failure) { throw unavailable(); }
    }

    @Override
    public ClientTransferResult transferAssignments(UUID transitionId, UUID agentUserId, UUID targetAgentId, UUID operationId, CorrelationId correlationId) {
        try {
            var response = client.post().uri("/internal/v1/promotion-transitions/{id}/client-transfers", transitionId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.get())
                    .header("X-Correlation-ID", correlationId.value())
                    .body(new TransferRequest(agentUserId, targetAgentId, operationId))
                    .retrieve().body(TransferState.class);
            if (response == null || !operationId.equals(response.operationId()) || !transitionId.equals(response.transitionId()) || !agentUserId.equals(response.agentUserId())
                    || response.blockActive() == null || response.remainingAssignmentCount() == null
                    || response.transferredCount() == null || response.transferredCount() <= 0 || !response.blockActive() || response.remainingAssignmentCount() != 0) throw unavailable();
            return new ClientTransferResult(
                    new ClientTransitionState(response.blockActive(), response.remainingAssignmentCount()),
                    response.transferredCount());
        } catch (HttpClientErrorException.Conflict refused) {
            throw new ClientTransferRejectedException();
        } catch (RuntimeException failure) { throw unavailable(); }
    }

    @Override
    public ClientTransitionState findTransition(UUID transitionId, UUID agentUserId) {
        try {
            State response = client.get().uri("/internal/v1/promotion-transitions/{id}", transitionId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.get()).retrieve().body(State.class);
            if (response == null || !agentUserId.equals(response.agentUserId())) throw unavailable();
            return state(transitionId, response);
        } catch (RuntimeException failure) { throw unavailable(); }
    }

    @Override
    public void cancelTransition(UUID transitionId, UUID agentUserId) {
        try {
            client.delete().uri("/internal/v1/promotion-transitions/{id}?agentUserId={agent}", transitionId, agentUserId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.get()).retrieve().toBodilessEntity();
        } catch (RuntimeException failure) { throw unavailable(); }
    }

    private static ClientTransitionState state(UUID id, State response) {
        if (response == null || !id.equals(response.transitionId()) || response.agentUserId() == null
                || response.blockActive() == null || response.remainingAssignmentCount() == null) throw unavailable();
        return new ClientTransitionState(response.blockActive(), response.remainingAssignmentCount());
    }

    @Override
    public void releaseCompletedTransition(UUID transitionId, UUID agentUserId) {
        try {
            client.post().uri("/internal/v1/promotion-transitions/{id}/release", transitionId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.get())
                    .body(new BlockRequest(agentUserId)).retrieve().toBodilessEntity();
        } catch (RuntimeException failure) { throw unavailable(); }
    }

    private static ProblemException unavailable() {
        return new ProblemException(Problem.CLIENT_TRANSITION_UNAVAILABLE);
    }

    record BlockRequest(UUID agentUserId) {}
    record TransferRequest(UUID agentUserId, UUID targetAgentId, UUID operationId) {}
    record State(UUID transitionId, UUID agentUserId, Boolean blockActive, Integer remainingAssignmentCount) {}
    record TransferState(UUID transitionId, UUID agentUserId, Boolean blockActive, Integer remainingAssignmentCount,
            Integer transferredCount, UUID operationId) {}
}
