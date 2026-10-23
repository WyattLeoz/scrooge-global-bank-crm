package com.scrooge.crm.engagementoutreach.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.nimbusds.jwt.JWTClaimsSet;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationDecision;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationPort;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationUnavailableException;
import com.scrooge.crm.engagementoutreach.domain.access.DenialReason;
import com.scrooge.crm.engagementoutreach.infrastructure.config.AuthorizationAdapterConfig;
import com.scrooge.crm.engagementoutreach.infrastructure.security.SecurityConfig;
import com.scrooge.crm.engagementoutreach.infrastructure.security.SecurityProblemHandler;
import com.scrooge.crm.engagementoutreach.infrastructure.web.CorrelationIdFilter;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The whole request security chain against real signed tokens: token validation, scopes, the
 * fail-closed caller check (demo roster), correlation ids and problem+json. Only the signing key
 * differs from production: tokens are signed here and verified with the matching public key.
 */
@WebMvcTest(MeController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, AuthorizationAdapterConfig.class, TestJwt.Config.class})
class SecurityTest {

    private static final String ME = "/api/v1/outreach/me";
    private static final String READ = TestJwt.READ;
    private static final String WRITE = TestJwt.WRITE;
    private static final String MAYA = TestJwt.MAYA;
    private static final String NADIA = TestJwt.NADIA;
    private static final String DORA = TestJwt.DORA;

    @Autowired
    private MockMvcTester mvc;

    @MockitoSpyBean
    private AuthorizationPort authorization;

    @Test
    void noTokenIs401Problem() {
        MvcTestResult result = mvc.get().uri(ME).exchange();

        assertThat(result).hasStatus(401).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("authentication-required");
        assertThat(result).bodyJson().extractingPath("$.type")
                .isEqualTo("https://api.scrooge.example/problems/authentication-required");
    }

    @Test
    void idTokenIsRejected() {
        assertThat(get(token(claims -> claims.claim("token_use", "id")))).hasStatus(401);
    }

    @Test
    void tokenForAnotherAppClientIsRejected() {
        assertThat(get(token(claims -> claims.claim("client_id", "some-other-app")))).hasStatus(401);
    }

    @Test
    void tokenFromAnotherIssuerIsRejected() {
        assertThat(get(token(claims -> claims.issuer("https://evil.example")))).hasStatus(401);
    }

    @Test
    void expiredTokenIsRejected() {
        assertThat(get(token(claims -> claims.expirationTime(Date.from(Instant.now().minus(Duration.ofMinutes(5)))))))
                .hasStatus(401);
    }

    @Test
    void tokenWithoutSessionClaimIsRejected() {
        assertThat(get(token(claims -> claims.claim("origin_jti", null)))).hasStatus(401);
    }

    @Test
    void readWithoutReadScopeIs403() {
        MvcTestResult result = get(token(claims -> claims.claim("scope", WRITE)));

        assertThat(result).hasStatus(403);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("insufficient-scope");
        verify(authorization, never()).authorize(any());
    }

    @Test
    void writeWithoutWriteScopeIs403() {
        MvcTestResult result = mvc.post().uri(ME).header("Authorization", "Bearer " + token(claims -> claims
                .claim("scope", READ))).exchange();

        assertThat(result).hasStatus(403);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("insufficient-scope");
    }

    @Test
    void subjectNotOnTheRosterIs403() {
        MvcTestResult result = get(token(claims -> claims.subject(DORA)));

        assertThat(result).hasStatus(403);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("user-not-authorized");
    }

    @Test
    void agentOnTheRosterIsAuthorized() {
        MvcTestResult result = get(token(claims -> { }));

        assertThat(result).hasStatus(200);
        assertThat(result).bodyJson().extractingPath("$.userId").isEqualTo(MAYA);
        assertThat(result).bodyJson().extractingPath("$.role").isEqualTo("AGENT");
    }

    @Test
    void adminGetsAdminRole() {
        assertThat(get(token(claims -> claims.subject(NADIA)))).bodyJson().extractingPath("$.role").isEqualTo("ADMIN");
    }

    @Test
    void everyRequestIsCheckedAfresh() {
        String token = token(claims -> { });

        get(token);
        get(token);

        verify(authorization, org.mockito.Mockito.times(2)).authorize(any());
    }

    @Test
    void expiredSessionIs401() {
        doReturn(new AuthorizationDecision.Denied(DenialReason.SESSION_EXPIRED_INACTIVITY))
                .when(authorization).authorize(any());

        MvcTestResult result = get(token(claims -> { }));

        assertThat(result).hasStatus(401);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("session-not-authorized");
    }

    @Test
    void unavailableAuthorizationIs503AndNeverGrants() {
        doThrow(new AuthorizationUnavailableException("user-management timed out at 10.0.3.7",
                new IllegalStateException("socket detail")))
                .when(authorization).authorize(any());

        MvcTestResult result = get(token(claims -> { }));

        assertThat(result).hasStatus(503).hasHeader("Retry-After", "5");
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("dependency-unavailable");
        assertThat(result).bodyText().doesNotContain("10.0.3.7", "timed out", "socket", "Exception");
    }

    @Test
    void suppliedCorrelationIdIsEchoed() {
        MvcTestResult result = mvc.get().uri(ME).header(CorrelationIdFilter.HEADER, "trace-123").exchange();

        assertThat(result).hasHeader(CorrelationIdFilter.HEADER, "trace-123");
        assertThat(result).bodyJson().extractingPath("$.correlationId").isEqualTo("trace-123");
    }

    @Test
    void unsafeCorrelationIdIsReplaced() {
        MvcTestResult result = mvc.get().uri(ME).header(CorrelationIdFilter.HEADER, "bad value\r\ninjected").exchange();

        String echoed = result.getResponse().getHeader(CorrelationIdFilter.HEADER);
        assertThat(UUID.fromString(echoed)).isNotNull();
    }

    @Test
    void unknownApiRouteIsProblem404() {
        MvcTestResult result = mvc.get().uri("/api/v1/outreach/nothing-here")
                .header("Authorization", "Bearer " + token(claims -> { })).exchange();

        assertThat(result).hasStatus(404).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("not-found");
    }

    @Test
    void nonApiRouteIsDenied() {
        assertThat(mvc.get().uri("/anything").header("Authorization", "Bearer " + token(claims -> { })).exchange())
                .hasStatus(403);
    }

    private MvcTestResult get(String token) {
        return mvc.get().uri(ME).header("Authorization", "Bearer " + token).exchange();
    }

    private static String token(Consumer<JWTClaimsSet.Builder> customizer) {
        return TestJwt.token(customizer);
    }
}
