package com.scrooge.crm.usermanagement.infrastructure.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** The fail-closed HTTP boundary: only a matching, complete block state is ever trusted. */
class HttpClientTransitionAdapterTest {

    private static final String BASE = "https://client-management.example.internal";
    private static final UUID TRANSITION = UUID.fromString("2f7c9d1e-4b6a-4c3d-8e5f-6a7b8c9d0e1f");
    private static final UUID AGENT = UUID.fromString("da64ccbc-bffa-4fac-9131-c92bbe4b951a");
    private static final UUID OPERATION = UUID.fromString("7d6cbbf2-c32f-4a69-ae76-196129fdf881");
    private static final UUID TARGET = UUID.fromString("4151cdea-7097-4a76-b527-6f67296e0146");

    @Test
    void transferAssignmentsForwardsTheRootBearerAndReportsTheMovedCount() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        var adapter = new HttpClientTransitionAdapter(builder.build(), () -> "synthetic-root-token");

        server.expect(requestTo(BASE + "/internal/v1/promotion-transitions/" + TRANSITION + "/client-transfers"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-root-token"))
                .andExpect(header("X-Correlation-ID", "transfer-correlation"))
                .andExpect(content().json("{\"agentUserId\":\"" + AGENT + "\",\"targetAgentId\":\"" + TARGET + "\",\"operationId\":\"" + OPERATION + "\"}"))
                .andRespond(withSuccess("""
                        {"transitionId":"%s","agentUserId":"%s","blockActive":true,"remainingAssignmentCount":0,"transferredCount":3,"operationId":"7d6cbbf2-c32f-4a69-ae76-196129fdf881"}
                        """.formatted(TRANSITION, AGENT), MediaType.APPLICATION_JSON));

        var result = adapter.transferAssignments(TRANSITION, AGENT, TARGET, OPERATION, new com.scrooge.crm.usermanagement.domain.CorrelationId("transfer-correlation"));

        assertThat(result.transferredCount()).isEqualTo(3);
        assertThat(result.state().blockActive()).isTrue();
        assertThat(result.state().remainingAssignmentCount()).isZero();
        server.verify();
    }

    @Test
    void aMismatchedTransferResponseFailsClosed() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        var adapter = new HttpClientTransitionAdapter(builder.build(), () -> "synthetic-root-token");

        server.expect(requestTo(BASE + "/internal/v1/promotion-transitions/" + TRANSITION + "/client-transfers"))
                .andRespond(withSuccess("""
                        {"transitionId":"%s","agentUserId":"%s","blockActive":true,"remainingAssignmentCount":0,"transferredCount":1,"operationId":"7d6cbbf2-c32f-4a69-ae76-196129fdf881"}
                        """.formatted(UUID.randomUUID(), AGENT), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.transferAssignments(TRANSITION, AGENT, TARGET, OPERATION, new com.scrooge.crm.usermanagement.domain.CorrelationId("transfer-correlation")))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.CLIENT_TRANSITION_UNAVAILABLE)
                .hasMessage("CLIENT_TRANSITION_UNAVAILABLE");
        server.verify();
    }

    @Test
    void readinessForAnotherAgentFailsClosed() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        var adapter = new HttpClientTransitionAdapter(builder.build(), () -> "synthetic-root-token");
        server.expect(requestTo(BASE + "/internal/v1/promotion-transitions/" + TRANSITION))
                .andRespond(withSuccess("""
                        {"transitionId":"%s","agentUserId":"%s","blockActive":true,"remainingAssignmentCount":0}
                        """.formatted(TRANSITION, TARGET), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter.findTransition(TRANSITION, AGENT))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.CLIENT_TRANSITION_UNAVAILABLE);
        server.verify();
    }

    @Test
    void blockAssignmentsForwardsTheRootBearerAndReportsTheTargetState() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        var adapter = new HttpClientTransitionAdapter(builder.build(), () -> "synthetic-root-token");

        server.expect(requestTo(BASE + "/internal/v1/promotion-transitions/" + TRANSITION))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-root-token"))
                .andExpect(content().json("{\"agentUserId\":\"" + AGENT + "\"}"))
                .andRespond(withSuccess("""
                        {"transitionId":"%s","agentUserId":"%s","blockActive":true,"remainingAssignmentCount":2}
                        """.formatted(TRANSITION, AGENT), MediaType.APPLICATION_JSON));

        var state = adapter.blockAssignments(TRANSITION, AGENT);

        assertThat(state.blockActive()).isTrue();
        assertThat(state.remainingAssignmentCount()).isEqualTo(2);
        server.verify();
    }

    @Test
    void findTransitionReportsReadinessFromTheSameStableTransition() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        var adapter = new HttpClientTransitionAdapter(builder.build(), () -> "synthetic-root-token");

        server.expect(requestTo(BASE + "/internal/v1/promotion-transitions/" + TRANSITION))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-root-token"))
                .andRespond(withSuccess("""
                        {"transitionId":"%s","agentUserId":"%s","blockActive":true,"remainingAssignmentCount":0}
                        """.formatted(TRANSITION, AGENT), MediaType.APPLICATION_JSON));

        assertThat(adapter.findTransition(TRANSITION, AGENT).readyForPromotion()).isTrue();
        server.verify();
    }

    @Test
    void cancelTransitionIssuesTheAgentScopedDelete() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        var adapter = new HttpClientTransitionAdapter(builder.build(), () -> "synthetic-root-token");

        server.expect(requestTo(BASE + "/internal/v1/promotion-transitions/" + TRANSITION + "?agentUserId=" + AGENT))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-root-token"))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        adapter.cancelTransition(TRANSITION, AGENT);

        server.verify();
    }

    @Test
    void aMismatchedTransitionOrAgentFailsClosed() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        var adapter = new HttpClientTransitionAdapter(builder.build(), () -> "synthetic-root-token");

        server.expect(requestTo(BASE + "/internal/v1/promotion-transitions/" + TRANSITION))
                .andRespond(withSuccess("""
                        {"transitionId":"%s","agentUserId":"%s","blockActive":true,"remainingAssignmentCount":0}
                        """.formatted(UUID.randomUUID(), AGENT), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/internal/v1/promotion-transitions/" + TRANSITION))
                .andRespond(withSuccess("""
                        {"transitionId":"%s","agentUserId":"%s","blockActive":true,"remainingAssignmentCount":0}
                        """.formatted(TRANSITION, UUID.randomUUID()), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.findTransition(TRANSITION, AGENT))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.CLIENT_TRANSITION_UNAVAILABLE);
        assertThatThrownBy(() -> adapter.blockAssignments(TRANSITION, AGENT))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.CLIENT_TRANSITION_UNAVAILABLE);
        server.verify();
    }

    @Test
    void anIncompleteStateFailsClosed() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        var adapter = new HttpClientTransitionAdapter(builder.build(), () -> "synthetic-root-token");

        server.expect(requestTo(BASE + "/internal/v1/promotion-transitions/" + TRANSITION))
                .andRespond(withSuccess("""
                        {"transitionId":"%s","agentUserId":"%s"}
                        """.formatted(TRANSITION, AGENT), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.blockAssignments(TRANSITION, AGENT))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.CLIENT_TRANSITION_UNAVAILABLE)
                .hasMessage("CLIENT_TRANSITION_UNAVAILABLE");
        server.verify();
    }

    @Test
    void aDependencyFailureFailsClosedAsUnavailable() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        var adapter = new HttpClientTransitionAdapter(builder.build(), () -> "synthetic-root-token");

        server.expect(requestTo(BASE + "/internal/v1/promotion-transitions/" + TRANSITION))
                .andRespond(withServerError());

        assertThatThrownBy(() -> adapter.blockAssignments(TRANSITION, AGENT))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.CLIENT_TRANSITION_UNAVAILABLE)
                .hasMessage("CLIENT_TRANSITION_UNAVAILABLE");
        server.verify();
    }

    @Test
    void aRedirectNeverReceivesTheForwardedRootBearer() throws Exception {
        AtomicReference<String> forwarded = new AtomicReference<>();
        AtomicBoolean redirectTargetHit = new AtomicBoolean();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/promotion-transitions/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            forwarded.set(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getResponseHeaders().add("Location", "/redirect-target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/redirect-target", exchange -> {
            redirectTargetHit.set(true);
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            Jwt jwt = Jwt.withTokenValue("synthetic-root-token").header("alg", "none").subject("root-sub").build();
            SecurityContextHolder.getContext().setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated("root-sub", jwt, List.of()));
            try {
                var adapter = new HttpClientTransitionAdapter(URI.create("http://127.0.0.1:" + server.getAddress().getPort()));

                assertThatThrownBy(() -> adapter.blockAssignments(TRANSITION, AGENT))
                        .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.CLIENT_TRANSITION_UNAVAILABLE);
            } finally {
                SecurityContextHolder.clearContext();
            }
            assertThat(forwarded.get()).isEqualTo("Bearer synthetic-root-token");
            assertThat(redirectTargetHit).isFalse();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void theBaseUrlMustBeAPlainHttpServiceUrl() {
        assertThatThrownBy(() -> new HttpClientTransitionAdapter(URI.create("ftp://client-management.example.internal")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpClientTransitionAdapter(URI.create("http://user:secret@client-management.example.internal")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpClientTransitionAdapter(URI.create("http://client-management.example.internal?target=elsewhere")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpClientTransitionAdapter(URI.create("http:///no-host")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
