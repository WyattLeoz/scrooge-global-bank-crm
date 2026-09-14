package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.CallingService;
import com.scrooge.crm.usermanagement.domain.SessionIdentity;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller boundary: which kind of token reaches which surface, and as what principal.
 *
 * <p>Requests carry real {@code Authorization: Bearer} headers and pass through the production
 * filter chain and {@code CognitoAuthenticationConverter}. Only decoding is stubbed - the
 * {@link JwtDecoder} mock returns a prepared token for each bearer value - so this proves the
 * access rules and principal mapping, not signature or claim validation, which
 * {@code CognitoAccessTokenValidatorTest} covers against really signed tokens.
 *
 * <p>Client IDs match {@code crm.service-auth} in the test resources.
 */
// The probe is imported explicitly: Spring Boot's test type-exclude filter keeps classes nested
// inside a test class out of component scanning, so listing it in controllers alone registers nothing.
@WebMvcTest(AuthorizationCheckController.class)
@Import({SecurityConfig.class, SecurityConfigTest.TestClock.class, SecurityConfigTest.ProbeController.class})
@MockitoBean(types = {AuthorizationCheckService.class, JwtDecoder.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class SecurityConfigTest {

    private static final Instant NOW = Instant.parse("2026-09-13T09:00:00Z");
    private static final Instant AUTH_TIME = Instant.parse("2026-09-13T08:00:00Z");
    private static final String HUMAN_CLIENT = "test-human-client";
    private static final String CLIENT_SERVICE_CLIENT = "test-client-service";
    private static final String INTERNAL_SCOPE = "user-management/authorization.check";

    @TestConfiguration
    static class TestClock {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    /** Test-only endpoints on each surface that echo the principal the chain produced. */
    @RestController
    static class ProbeController {

        @GetMapping("/api/v1/security-probe")
        String humanProbe(@AuthenticationPrincipal SessionIdentity caller) {
            return caller.subject();
        }

        @PostMapping("/internal/v1/security-probe")
        String serviceProbe(@AuthenticationPrincipal CallingService caller, @RequestBody String ignoredBody) {
            return caller.name();
        }

        @GetMapping("/outside-the-declared-surfaces")
        String outside() {
            return "reached";
        }
    }

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final AuthorizationCheckService authorizationChecks;

    SecurityConfigTest(MockMvcTester mvc, JwtDecoder jwtDecoder, AuthorizationCheckService authorizationChecks) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.authorizationChecks = authorizationChecks;
    }

    private static Jwt.Builder accessToken(String clientId) {
        return Jwt.withTokenValue("decoded")
                .header("alg", "RS256")
                .issuedAt(NOW)
                .expiresAt(NOW.plusSeconds(3600))
                .claim("token_use", "access")
                .claim("client_id", clientId);
    }

    private static Jwt humanToken(String scope) {
        return accessToken(HUMAN_CLIENT)
                .subject("user-sub-1")
                .claim("origin_jti", "family-1")
                .claim("auth_time", AUTH_TIME.getEpochSecond())
                .claim("scope", scope)
                .build();
    }

    private static Jwt serviceToken(String scope) {
        return accessToken(CLIENT_SERVICE_CLIENT).subject(CLIENT_SERVICE_CLIENT).claim("scope", scope).build();
    }

    @BeforeEach
    void preparedTokens() {
        when(jwtDecoder.decode("human-token")).thenReturn(humanToken("openid email"));
        when(jwtDecoder.decode("human-token-claiming-internal-scope")).thenReturn(humanToken("openid " + INTERNAL_SCOPE));
        when(jwtDecoder.decode("service-token")).thenReturn(serviceToken(INTERNAL_SCOPE));
        when(jwtDecoder.decode("unscoped-service-token")).thenReturn(serviceToken("some-other/scope"));
        when(jwtDecoder.decode("rejected-token")).thenThrow(new BadJwtException("Jwt expired at 2026-09-13T08:00:00Z"));
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    @Test
    void aRequestWithoutATokenIsUnauthorizedWithAProblemBody() {
        assertThat(mvc.get().uri("/api/v1/security-probe"))
                .hasStatus(401)
                .hasHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo(401);
    }

    @Test
    void aRejectedTokenIsUnauthorizedWithoutSayingWhyOrEchoingIt() {
        assertThat(mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("rejected-token")))
                .hasStatus(401)
                .bodyText()
                .doesNotContain("rejected-token")
                .doesNotContain("expired");
    }

    @Test
    void aHumanTokenReachesUserApisAsItsSessionIdentity() {
        assertThat(mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatusOk()
                .bodyText()
                .isEqualTo("user-sub-1");
    }

    @Test
    void aServiceTokenIsForbiddenOnUserApis() {
        assertThat(mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("service-token")))
                .hasStatus(403)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void aServiceTokenWithTheScopeReachesInternalApisAsTheServiceItsClientBelongsTo() {
        // The body claims to be another service. The identity comes from client_id, never the body.
        assertThat(mvc.post()
                        .uri("/internal/v1/security-probe")
                        .header(HttpHeaders.AUTHORIZATION, bearer("service-token"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callingService\":\"TRANSACTION_SERVICE\",\"clientId\":\"test-transaction-service\"}"))
                .hasStatusOk()
                .bodyText()
                .isEqualTo("CLIENT_SERVICE");
    }

    @Test
    void aServiceTokenWithoutTheScopeIsForbiddenOnInternalApis() {
        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .header(HttpHeaders.AUTHORIZATION, bearer("unscoped-service-token"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .hasStatus(403);

        verify(authorizationChecks, never()).check(any(), any(), any());
    }

    @Test
    void aHumanTokenIsForbiddenOnInternalApisEvenIfItCarriesTheInternalScope() {
        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .header(HttpHeaders.AUTHORIZATION, bearer("human-token-claiming-internal-scope"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"subject":"user-sub-1","originJti":"family-1","authTime":"2026-09-13T08:00:00Z","activityEligible":true,"userInitiated":true}
                                """))
                .hasStatus(403);

        verify(authorizationChecks, never()).check(any(), any(), any());
    }

    @Test
    void aPathOutsideTheDeclaredSurfacesIsDeniedEvenToAValidCaller() {
        assertThat(mvc.get().uri("/outside-the-declared-surfaces").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
    }
}
