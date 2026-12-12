package com.scrooge.crm.meetingcopilot.infrastructure.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.access.CrmUnavailableException;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * The access check against a MOCKED client-management (a real one is never
 * called in the suite). What it proves is the copilot's side of invariant 1:
 * a clear yes only when client-management says the Agent can read the client,
 * a clear no on 401/403/404, and a fail-closed error - never a yes - on
 * anything it cannot trust.
 */
class RestAgentClientAccessAdapterTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID CLIENT_ID = UUID.randomUUID();
    private static final String CLIENT_URL = "http://client-management.test/api/v1/clients/" + CLIENT_ID;

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://client-management.test");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final RestAgentClientAccessAdapter adapter = new RestAgentClientAccessAdapter(builder.build());

    @AfterEach
    void clearCaller() {
        SecurityContextHolder.clearContext();
    }

    private static void signInAs(UUID agentId) {
        Jwt jwt = Jwt.withTokenValue("agent-token").header("alg", "RS256").subject(agentId.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @Test
    void anAgentIsAssignedAClientWhenClientManagementLetsThemReadIt() {
        signInAs(AGENT_ID);
        server.expect(requestTo(CLIENT_URL)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"clientId\":\"" + CLIENT_ID + "\"}", MediaType.APPLICATION_JSON));

        assertThat(adapter.isAssigned(AGENT_ID, CLIENT_ID)).isTrue();
        server.verify();
    }

    @Test
    void anAgentIsNotAssignedAClientClientManagementDoesNotShowThem() {
        signInAs(AGENT_ID);
        // Client-management answers 404 for a client that is missing, deleted or another Agent's.
        server.expect(requestTo(CLIENT_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(adapter.isAssigned(AGENT_ID, CLIENT_ID)).isFalse();
        server.verify();
    }

    @Test
    void aRefusedSessionOrRoleIsAClearNoNotAnError() {
        signInAs(AGENT_ID);
        server.expect(requestTo(CLIENT_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        server.expect(requestTo(CLIENT_URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThat(adapter.isAssigned(AGENT_ID, CLIENT_ID)).isFalse();
        assertThat(adapter.isAssigned(AGENT_ID, CLIENT_ID)).isFalse();
        server.verify();
    }

    @Test
    void failsClosedWhenClientManagementCannotAnswer() {
        signInAs(AGENT_ID);
        server.expect(requestTo(CLIENT_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        server.expect(requestTo(CLIENT_URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo(CLIENT_URL)).andRespond(withException(new IOException("connection refused")));

        assertThatThrownBy(() -> adapter.isAssigned(AGENT_ID, CLIENT_ID)).isInstanceOf(CrmUnavailableException.class);
        assertThatThrownBy(() -> adapter.isAssigned(AGENT_ID, CLIENT_ID)).isInstanceOf(CrmUnavailableException.class);
        assertThatThrownBy(() -> adapter.isAssigned(AGENT_ID, CLIENT_ID)).isInstanceOf(CrmUnavailableException.class);
        server.verify();
    }

    @Test
    void aTokenBelongingToADifferentAgentIsNeverAskedAbout() {
        signInAs(UUID.randomUUID());

        // No request is expected: asking would answer for the token's owner, not the Agent named.
        assertThat(adapter.isAssigned(AGENT_ID, CLIENT_ID)).isFalse();
        server.verify();
    }

    @Test
    void withoutABearerTokenNobodyIsAssignedAnything() {
        assertThat(adapter.isAssigned(AGENT_ID, CLIENT_ID)).isFalse();
        server.verify();
    }
}
