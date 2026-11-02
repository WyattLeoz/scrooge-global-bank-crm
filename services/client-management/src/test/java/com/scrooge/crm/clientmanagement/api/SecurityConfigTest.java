package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.security.CurrentSessionRejectedException;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

@WebMvcTest(SecurityProbeController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles({"test", "security-probe"})
// The test profile switches springdoc on for the contract tests; deployed profiles leave it off.
@TestPropertySource(properties = "springdoc.api-docs.enabled=false")
class SecurityConfigTest {

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    ClientOperationAuthorizationService liveAuthorization;

    @MockitoBean
    TransactionReadAuditRecorder transactionReadAudit;

    private final MockMvcTester mvc;

    @Autowired
    SecurityConfigTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @BeforeEach
    void enabledAgentIsAuthorized() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean())).thenReturn(actor());
    }

    @Test
    void missingTokenCannotReadPublicApi() {
        var result = mvc.get().uri("/api/v1/security-probe")
            .header(CorrelationIdFilter.HEADER, "security-test-1")
            .exchange();

        assertThat(result)
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .hasContentTypeCompatibleWith("application/problem+json")
            .hasHeader(CorrelationIdFilter.HEADER, "security-test-1");
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("authentication-required");
        assertThat(result).bodyJson().extractingPath("$.correlationId").asString().isEqualTo("security-test-1");
    }

    @Test
    void readScopeAllowsGet() {
        var result = mvc.get().uri("/api/v1/security-probe")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.result").asString().isEqualTo("ok");
    }

    @Test
    void enabledAgentPassesCurrentStateCheckBeforeController() {
        var result = mvc.get().uri("/api/v1/security-probe")
            .header(CorrelationIdFilter.HEADER, "security-live-1")
            .header("X-CRM-User-Initiated", "true")
            .with(authentication(identityAuthentication()))
            .exchange();

        assertThat(result).hasStatusOk();
    }

    @Test
    void disallowedCurrentRoleOrStatusReturnsForbidden() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new ClientForbiddenException());

        var result = mvc.get().uri("/api/v1/security-probe")
            .with(authentication(identityAuthentication()))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("operation-forbidden");
    }

    @Test
    void invalidCurrentSessionReturnsUnauthorized() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new CurrentSessionRejectedException());

        var result = mvc.get().uri("/api/v1/security-probe")
            .with(authentication(identityAuthentication()))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("session-not-authorized");
    }

    @Test
    void unavailableCurrentStateDependencyReturnsServiceUnavailable() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new DependencyUnavailableException("User Management"));

        var result = mvc.get().uri("/api/v1/security-probe")
            .with(authentication(identityAuthentication()))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("dependency-unavailable");
    }

    @Test
    void wrongScopeCannotReadPublicApi() {
        var result = mvc.get().uri("/api/v1/security-probe")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).hasContentTypeCompatibleWith("application/problem+json");
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    @Test
    void writeScopeAllowsMutation() {
        var result = mvc.post().uri("/api/v1/security-probe")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatusOk();
    }

    @Test
    void internalScopeIsIndependentFromFrontendScopes() {
        var denied = mvc.get().uri("/internal/v1/security-probe")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();
        var allowed = mvc.get().uri("/internal/v1/security-probe")
            .with(jwt().jwt(token -> token
                .subject("account-service")
                .claim("client_id", "account-service-client")
                .claim("scope", "client-management/internal.access")))
            .exchange();

        assertThat(denied).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(allowed).hasStatusOk();
    }

    @Test
    void unclassifiedRouteIsDeniedEvenWithAnAuthenticatedToken() {
        var result = mvc.get().uri("/unclassified/security-probe")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "frontend-client")
                .claim("scope", "client-management/clients.read client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).hasContentTypeCompatibleWith("application/problem+json");
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    @Test
    void onlyHealthIsAnonymous() {
        assertThat(mvc.get().uri("/actuator/health").exchange()).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.get().uri("/actuator/health/liveness").exchange()).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.get().uri("/actuator/health/readiness").exchange()).hasStatus(HttpStatus.NOT_FOUND);
        for (String path : new String[] {"/actuator/info", "/actuator/metrics", "/actuator/prometheus", "/v3/api-docs",
            "/v3/api-docs.yaml", "/swagger-ui.html", "/swagger-ui/index.html"}) {
            assertThat(mvc.get().uri(path).exchange()).as(path).hasStatus(HttpStatus.UNAUTHORIZED);
        }
    }

    @Test
    void promotionTransitionsTakeOnlyAStaffMembersCrmToken() {
        String path = "/internal/v1/promotion-transitions/" + UUID.randomUUID();
        // 404: past security, and the security probe has no promotion controller.
        assertThat(mvc.post().uri(path).with(authentication(staff("test-frontend-client"))).exchange())
            .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.post().uri(path).with(authentication(staff("unlisted-client"))).exchange())
            .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.post().uri(path).with(jwt().jwt(token -> token.subject("machine")
            .claim("client_id", "account-service-client")
            .claim("scope", "client-management/internal.access"))).exchange())
            .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.post().uri(path).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Nested
    @TestPropertySource(properties = "springdoc.api-docs.enabled=true")
    class WhereSpringdocIsSwitchedOn {

        @Test
        void theApiDocsAnswerAnonymouslyAndMetricsStayClosed() {
            assertThat(mvc.get().uri("/v3/api-docs").exchange()).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(mvc.get().uri("/swagger-ui.html").exchange()).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(mvc.get().uri("/actuator/metrics").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
            assertThat(mvc.get().uri("/actuator/health/readiness").exchange()).hasStatus(HttpStatus.NOT_FOUND);
        }
    }

    private static UsernamePasswordAuthenticationToken staff(String clientId) {
        return UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity("root-sub", "root-family", Instant.parse("2026-09-18T05:59:00Z"), clientId, Set.of()),
            null,
            Set.of()
        );
    }

    private UsernamePasswordAuthenticationToken identityAuthentication() {
        return UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity(
                "agent-123",
                "refresh-family-123",
                Instant.parse("2026-09-18T05:59:00Z"),
                "frontend-client",
                Set.of("client-management/clients.read")
            ),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_client-management/clients.read"))
        );
    }

    private Actor actor() {
        return new Actor(
            "agent-123",
            "refresh-family-123",
            Instant.parse("2026-09-18T05:59:00Z"),
            "frontend-client",
            Set.of("client-management/clients.read"),
            UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1"),
            "SG-TEST-ENTITY"
        );
    }
}
