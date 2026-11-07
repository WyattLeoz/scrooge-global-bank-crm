package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckTrace;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.infrastructure.security.CognitoAuthenticationConverter;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestConstructor;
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
@MockitoBean(types = {AuthorizationCheckService.class, JwtDecoder.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class AuthorizationCheckControllerTest {

    private static final Instant NOW = Instant.parse("2026-09-10T09:00:00Z");
    /**
     * Must match {@code crm.service-auth.internal-scope} in the test resources, because the
     * tokens below are minted from it. That makes this constant evidence of the access rule
     * and not of the scope's value - agreeing with a misconfigured service would look
     * identical. {@code InternalScopeContractTest} is what pins the value to the contract.
     */
    private static final String INTERNAL_SCOPE = "user-management/authorization.check";

    /**
     * A machine caller needs both authorities on {@code /internal/**}. How a real token earns
     * them is {@code SecurityConfigTest}'s concern; these tests grant them directly.
     */
    private static final GrantedAuthority SERVICE_CALLER =
            new SimpleGrantedAuthority(CognitoAuthenticationConverter.SERVICE_CALLER);
    private static final GrantedAuthority INTERNAL_SCOPE_AUTHORITY = new SimpleGrantedAuthority("SCOPE_" + INTERNAL_SCOPE);

    @TestConfiguration
    static class TestClock {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    private final MockMvcTester mvc;
    private final AuthorizationCheckService authorizationChecks;

    AuthorizationCheckControllerTest(
            MockMvcTester mvc, AuthorizationCheckService authorizationChecks) {
        this.mvc = mvc;
        this.authorizationChecks = authorizationChecks;
    }

    /**
     * Stubbed so the resource-server auto-configuration backs off and never
     * fetches a discovery document. Authentication itself is supplied directly
     * by the {@code jwt()} post-processor, so no real decoding happens here —
     * which also means this test proves the access rules, not token validation.
     */
    private static String body() {
        return """
                {"subject":"subject-1","originJti":"family-1","authTime":"2026-09-10T08:00:00Z","activityEligible":true,"userInitiated":true}
                """;
    }

    @Test
    void grantedCheckReturnsRoleAndStatus() {
        UUID userId = UUID.randomUUID();
        when(authorizationChecks.check(any(SessionIdentity.class), any(SessionActivity.class), any(CorrelationId.class), any(AuthorizationCheckTrace.class)))
                .thenReturn(AuthorizationDecision.granted(userId, Role.AGENT, AccountStatus.ACTIVE));

        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body())
                        .with(jwt().authorities(SERVICE_CALLER, INTERNAL_SCOPE_AUTHORITY)))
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
        when(authorizationChecks.check(any(SessionIdentity.class), any(SessionActivity.class), any(CorrelationId.class), any(AuthorizationCheckTrace.class)))
                .thenReturn(AuthorizationDecision.denied(
                        AuthorizationDecision.DenialReason.SESSION_EXPIRED_ABSOLUTE));

        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body())
                        .with(jwt().authorities(SERVICE_CALLER, INTERNAL_SCOPE_AUTHORITY)))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.denialReason")
                .isEqualTo("SESSION_EXPIRED_ABSOLUTE");
    }

    @Test
    void deniedCheckDisclosesNoRoleOrAccountStatus() {
        // A denied check must not let a caller probe whether a user exists or
        // what role they hold.
        when(authorizationChecks.check(any(SessionIdentity.class), any(SessionActivity.class), any(CorrelationId.class), any(AuthorizationCheckTrace.class)))
                .thenReturn(AuthorizationDecision.denied(
                        AuthorizationDecision.DenialReason.SESSION_UNKNOWN));

        var response = mvc.post()
                .uri("/internal/v1/authorization-checks")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body())
                .with(jwt().authorities(SERVICE_CALLER, INTERNAL_SCOPE_AUTHORITY));

        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.userId").isNull();
        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.role").isNull();
        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.accountStatus").isNull();
    }

    @Test
    void requestWithoutATokenIsRejectedAndNeverReachesTheService() {
        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body()))
                .hasStatus(401);

        verify(authorizationChecks, never()).check(any(), any(), any(), any());
    }

    @Test
    void serviceCallerWithoutTheInternalScopeIsForbidden() {
        // A machine client that was not granted the scope cannot reach the check. A human
        // caller is refused regardless of scope; SecurityConfigTest covers that case.
        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body())
                        .with(jwt().authorities(SERVICE_CALLER, new SimpleGrantedAuthority("SCOPE_openid"))))
                .hasStatus(403);

        verify(authorizationChecks, never()).check(any(), any(), any(), any());
    }

    @Test
    void missingTokenDerivedFieldsAreRejectedAsBadRequest() {
        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activityEligible\":true,\"userInitiated\":true}")
                        .with(jwt().authorities(SERVICE_CALLER, INTERNAL_SCOPE_AUTHORITY)))
                .hasStatus(400);

        verify(authorizationChecks, never()).check(any(), any(), any(), any());
    }

    @Test
    void activityFlagsArePassedThroughToTheService() {
        // Both flags must reach the service unchanged: it is the one that
        // decides they are jointly necessary, and neither may be inferred here.
        SessionIdentity identity = new SessionIdentity(
                "subject-1", "family-1", Instant.parse("2026-09-10T08:00:00Z"));
        SessionActivity activity = new SessionActivity(false, true);
        when(authorizationChecks.check(eq(identity), eq(activity), any(CorrelationId.class), any(AuthorizationCheckTrace.class)))
                .thenReturn(AuthorizationDecision.granted(
                        UUID.randomUUID(), Role.ADMIN, AccountStatus.ACTIVE));

        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"subject":"subject-1","originJti":"family-1","authTime":"2026-09-10T08:00:00Z","activityEligible":false,"userInitiated":true}
                                """)
                        .with(jwt().authorities(SERVICE_CALLER, INTERNAL_SCOPE_AUTHORITY)))
                .hasStatusOk();

        // The correlation ID is server-minted, so only its presence is asserted.
        verify(authorizationChecks).check(eq(identity), eq(activity), any(CorrelationId.class), any(AuthorizationCheckTrace.class));
    }
}
