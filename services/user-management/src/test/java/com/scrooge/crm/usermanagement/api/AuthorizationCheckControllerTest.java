package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.usermanagement.domain.AccountStatus;
import com.scrooge.crm.usermanagement.domain.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.Role;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * The authorisation-check endpoint and the access rules guarding it.
 *
 * <p>A slice test: no database, no Docker, {@link AuthorizationCheckService}
 * mocked. It verifies transport and authorisation — status codes, the response
 * contract, and who may reach the endpoint at all. What the service decides is
 * covered by its own tests; this covers how that decision is exposed.
 */
@WebMvcTest(AuthorizationCheckController.class)
@Import({SecurityConfig.class, AuthorizationCheckControllerTest.TestClock.class})
class AuthorizationCheckControllerTest {

    private static final Instant NOW = Instant.parse("2026-09-10T09:00:00Z");
    private static final String INTERNAL_SCOPE = "crm-user-management/authorization-check";

    @TestConfiguration
    static class TestClock {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private AuthorizationCheckService authorizationChecks;

    /**
     * Stubbed so the resource-server auto-configuration backs off and never
     * fetches a discovery document. Authentication itself is supplied directly
     * by the {@code jwt()} post-processor, so no real decoding happens here —
     * which also means this test proves the access rules, not token validation.
     */
    @MockitoBean
    private JwtDecoder jwtDecoder;

    private static String body(UUID sessionId) {
        return """
                {"sessionId":"%s","activityEligible":true,"userInitiated":true}
                """.formatted(sessionId);
    }

    @Test
    void grantedCheckReturnsRoleAndStatus() {
        UUID sessionId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(authorizationChecks.check(eq(sessionId), anyBoolean(), anyBoolean()))
                .thenReturn(AuthorizationDecision.granted(userId, Role.AGENT, AccountStatus.ACTIVE));

        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(sessionId))
                        .with(jwt().authorities(() -> "SCOPE_" + INTERNAL_SCOPE)))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.granted")
                .isEqualTo(true);
    }

    @Test
    void deniedCheckReturnsOkWithReasonRatherThanAnErrorStatus() {
        // The check itself succeeded; it produced an authoritative negative.
        // The caller turns that into a status for its own end user, and needs
        // to distinguish "denied" from "could not determine".
        UUID sessionId = UUID.randomUUID();
        when(authorizationChecks.check(eq(sessionId), anyBoolean(), anyBoolean()))
                .thenReturn(AuthorizationDecision.denied(
                        AuthorizationDecision.DenialReason.SESSION_EXPIRED_ABSOLUTE));

        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(sessionId))
                        .with(jwt().authorities(() -> "SCOPE_" + INTERNAL_SCOPE)))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.denialReason")
                .isEqualTo("SESSION_EXPIRED_ABSOLUTE");
    }

    @Test
    void deniedCheckDisclosesNoRoleOrAccountStatus() {
        // A denied check must not let a caller probe whether a user exists or
        // what role they hold.
        UUID sessionId = UUID.randomUUID();
        when(authorizationChecks.check(eq(sessionId), anyBoolean(), anyBoolean()))
                .thenReturn(AuthorizationDecision.denied(
                        AuthorizationDecision.DenialReason.SESSION_UNKNOWN));

        var response = mvc.post()
                .uri("/internal/v1/authorization-checks")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(sessionId))
                .with(jwt().authorities(() -> "SCOPE_" + INTERNAL_SCOPE));

        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.userId").isNull();
        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.role").isNull();
        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.accountStatus").isNull();
    }

    @Test
    void requestWithoutATokenIsRejectedAndNeverReachesTheService() {
        UUID sessionId = UUID.randomUUID();

        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(sessionId)))
                .hasStatus(401);

        verify(authorizationChecks, never()).check(any(), anyBoolean(), anyBoolean());
    }

    @Test
    void tokenWithoutTheInternalScopeIsForbidden() {
        // An end user's token carries CRM scopes, never this one, so forwarding
        // a user token cannot reach this endpoint.
        UUID sessionId = UUID.randomUUID();

        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(sessionId))
                        .with(jwt().authorities(() -> "SCOPE_openid")))
                .hasStatus(403);

        verify(authorizationChecks, never()).check(any(), anyBoolean(), anyBoolean());
    }

    @Test
    void missingSessionIdIsRejectedAsBadRequest() {
        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activityEligible\":true,\"userInitiated\":true}")
                        .with(jwt().authorities(() -> "SCOPE_" + INTERNAL_SCOPE)))
                .hasStatus(400);

        verify(authorizationChecks, never()).check(any(), anyBoolean(), anyBoolean());
    }

    @Test
    void activityFlagsArePassedThroughToTheService() {
        // Both flags must reach the service unchanged: it is the one that
        // decides they are jointly necessary, and neither may be inferred here.
        UUID sessionId = UUID.randomUUID();
        when(authorizationChecks.check(eq(sessionId), eq(false), eq(true)))
                .thenReturn(AuthorizationDecision.granted(
                        UUID.randomUUID(), Role.ADMIN, AccountStatus.ACTIVE));

        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sessionId":"%s","activityEligible":false,"userInitiated":true}
                                """.formatted(sessionId))
                        .with(jwt().authorities(() -> "SCOPE_" + INTERNAL_SCOPE)))
                .hasStatusOk();

        verify(authorizationChecks).check(sessionId, false, true);
    }
}
