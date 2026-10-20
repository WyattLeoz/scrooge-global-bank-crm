package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCursorResetService;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(ImportMaintenanceController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles("test")
class ImportMaintenanceControllerSecurityTest {
    @MockitoBean JwtDecoder jwtDecoder;
    @MockitoBean ImportCursorResetService resets;
    @MockitoBean ClientOperationAuthorizationService liveAuthorization;
    @MockitoBean TransactionReadAuditRecorder transactionReadAudit;
    private final MockMvcTester mvc;

    @Autowired
    ImportMaintenanceControllerSecurityTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @Test
    void rejectsMissingAuthentication() {
        assertThat(mvc.post().uri("/internal/v1/import-maintenance/cursor")
            .contentType(MediaType.APPLICATION_JSON).content(body()).exchange())
            .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void rejectsTokenWithoutInternalScope() {
        assertThat(mvc.post().uri("/internal/v1/import-maintenance/cursor")
            .contentType(MediaType.APPLICATION_JSON).content(body())
            .with(authentication(authToken("SCOPE_accounts.write"))).exchange())
            .hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void acceptsTokenWithInternalScope() {
        assertThat(mvc.post().uri("/internal/v1/import-maintenance/cursor")
            .contentType(MediaType.APPLICATION_JSON).content(body())
            .with(authentication(authToken("SCOPE_client-management/internal.access"))).exchange())
            .hasStatus(HttpStatus.NO_CONTENT);
    }

    private static UsernamePasswordAuthenticationToken authToken(String authority) {
        var identity = new AccessTokenIdentity("maintenance-machine", "origin", Instant.EPOCH,
            "maintenance-client", Set.of(authority.substring("SCOPE_".length())));
        return new UsernamePasswordAuthenticationToken(identity, "n/a",
            List.of(new SimpleGrantedAuthority(authority)));
    }

    private static String body() {
        return "{\"sourceSystem\":\"CORE-BANK\",\"targetCursor\":\"cursor-1\","
            + "\"reason\":\"approved rewind\"}";
    }
}
