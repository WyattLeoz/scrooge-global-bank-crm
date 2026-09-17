package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;

@WebMvcTest(SecurityProbeController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles({"test", "security-probe"})
class SecurityConfigTest {

    @MockitoBean
    JwtDecoder jwtDecoder;

    private final MockMvcTester mvc;

    @Autowired
    SecurityConfigTest(MockMvcTester mvc) {
        this.mvc = mvc;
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
    void documentedOperationalRoutesAreNotBlockedByAuthentication() {
        assertThat(mvc.get().uri("/actuator/health").exchange()).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.get().uri("/actuator/info").exchange()).hasStatus(HttpStatus.NOT_FOUND);
    }
}
