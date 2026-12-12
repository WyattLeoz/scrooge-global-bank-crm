package com.scrooge.crm.meetingcopilot.infrastructure.crm;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.access.CrmUnavailableException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * "Runs with the Agent's own permissions, never broader" is only true if what
 * goes to the CRM is the caller's own token - and nothing else, from nobody
 * else. A request with no such token must not be sent at all.
 */
class CallerBearerTokenInterceptorTest {

    private final RestClient.Builder builder = RestClient.builder()
            .baseUrl("http://crm.test")
            .requestInterceptor(new CallerBearerTokenInterceptor());
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final RestClient client = builder.build();

    @AfterEach
    void clearCaller() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void forwardsTheCallersOwnTokenAndMarksTheRequestUserInitiated() {
        Jwt jwt = Jwt.withTokenValue("the-agents-own-token").header("alg", "RS256").subject(UUID.randomUUID().toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        server.expect(requestTo("http://crm.test/ping"))
                .andExpect(header("Authorization", "Bearer the-agents-own-token"))
                .andExpect(header("X-CRM-User-Initiated", "true"))
                .andRespond(withSuccess());

        client.get().uri("/ping").retrieve().toBodilessEntity();

        server.verify();
    }

    @Test
    void sendsNothingWhenThereIsNoCaller() {
        assertThatThrownBy(() -> client.get().uri("/ping").retrieve().toBodilessEntity())
                .isInstanceOf(CrmUnavailableException.class);
        server.verify();
    }

    @Test
    void sendsNothingForACallerThatDidNotAuthenticateWithABearerToken() {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("someone", "pw", List.of()));

        assertThatThrownBy(() -> client.get().uri("/ping").retrieve().toBodilessEntity())
                .isInstanceOf(CrmUnavailableException.class);
        server.verify();
    }
}
