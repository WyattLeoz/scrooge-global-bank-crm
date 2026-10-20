package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.client.ClientEligibilityDecision;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.client.ClientService;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import java.time.Instant;
import java.util.UUID;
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
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(ClientEligibilityController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles("test")
class ClientEligibilityControllerTest {

    private static final Instant NOW = Instant.parse("2026-09-19T03:00:00Z");
    private static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    private static final String AGENT_ID = "8d6648bb-8a15-4b44-9a82-ca5f8d34beb1";
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    ClientOperationAuthorizationService liveAuthorization;

    @MockitoBean
    TransactionReadAuditRecorder transactionReadAudit;

    @MockitoBean
    ClientService clientService;

    private final MockMvcTester mvc;

    @Autowired
    ClientEligibilityControllerTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @Test
    void unauthenticatedRequestReturns401Problem() {
        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validJson())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/authentication-required");
    }

    @Test
    void humanScopeTokenReturns403Forbidden() {
        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validJson())
            .with(jwt().jwt(token -> token
                .subject("agent-user")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/insufficient-scope");
    }

    @Test
    void validMachineTokenAndEligibleClientReturns200OkWithEligibleTrue() throws Exception {
        when(clientService.checkEligibility(CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID)).thenReturn(
            ClientEligibilityDecision.eligible(CLIENT_ID, LEGAL_ENTITY_ID, "ACTIVE", "APPROVED", NOW)
        );

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .header(CorrelationIdFilter.HEADER, "corr-elig-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validJson())
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.eligible").asBoolean().isTrue();
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(CLIENT_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.legalEntityId").asString().isEqualTo(LEGAL_ENTITY_ID);
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("ACTIVE");
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("APPROVED");
        assertThat(result).bodyJson().extractingPath("$.reason").isNull();
        assertThat(result).bodyJson().extractingPath("$.checkedAt").asString().isEqualTo("2026-09-19T03:00:00Z");

        // Zero PII assertions
        assertThat(result.getResponse().getContentAsString()).doesNotContain("firstName");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("lastName");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("email");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("phoneNumber");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("address");
    }

    @Test
    void unverifiedClientReturns200OkWithEligibleFalseAndReason() {
        when(clientService.checkEligibility(CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID)).thenReturn(
            ClientEligibilityDecision.ineligible(CLIENT_ID, LEGAL_ENTITY_ID, "INACTIVE", "UNVERIFIED", "CLIENT_UNVERIFIED", NOW)
        );

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .header(CorrelationIdFilter.HEADER, "corr-elig-2")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validJson())
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.eligible").asBoolean().isFalse();
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(CLIENT_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.legalEntityId").asString().isEqualTo(LEGAL_ENTITY_ID);
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("INACTIVE");
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("UNVERIFIED");
        assertThat(result).bodyJson().extractingPath("$.reason").asString().isEqualTo("CLIENT_UNVERIFIED");
        assertThat(result).bodyJson().extractingPath("$.checkedAt").asString().isEqualTo("2026-09-19T03:00:00Z");
    }

    @Test
    void nonExistentClientReturns200OkWithEligibleFalseAndClientNotFound() {
        when(clientService.checkEligibility(CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID)).thenReturn(
            ClientEligibilityDecision.ineligible(CLIENT_ID, LEGAL_ENTITY_ID, null, null, "CLIENT_NOT_FOUND", NOW)
        );

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validJson())
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.eligible").asBoolean().isFalse();
        assertThat(result).bodyJson().extractingPath("$.reason").asString().isEqualTo("CLIENT_NOT_FOUND");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").isNull();
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").isNull();
    }

    @Test
    void malformedBodyReturns400BadRequest() {
        String invalidJson = """
            {
              "clientId": "not-a-uuid",
              "requestingActorId": "",
              "legalEntityId": ""
            }
            """;

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .contentType(MediaType.APPLICATION_JSON)
            .content(invalidJson)
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/malformed-request");
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor machineJwt() {
        return jwt().jwt(token -> token
            .subject("account-management-m2m")
            .claim("client_id", "test-account-service-client")
            .claim("scope", "client-management/internal.access"));
    }

    private static String validJson() {
        return """
            {
              "clientId": "%s",
              "requestingActorId": "%s",
              "legalEntityId": "%s"
            }
            """.formatted(CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID);
    }
}
