package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import java.util.List;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientService;
import com.scrooge.crm.clientmanagement.domain.onboarding.ClientOnboardingService;
import com.scrooge.crm.clientmanagement.domain.onboarding.ClientDocument;
import java.time.Duration;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest(ClientController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles("test")
class ClientControllerTest {

    private static final Instant NOW = Instant.parse("2026-09-18T10:00:00Z");
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    ClientOperationAuthorizationService liveAuthorization;

    @MockitoBean
    TransactionReadAuditRecorder transactionReadAudit;

    @MockitoBean
    ClientService clientService;

    @MockitoBean
    ClientOnboardingService onboardingService;

    private final MockMvcTester mvc;

    @Autowired
    ClientControllerTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @BeforeEach
    void defaultActiveAgent() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean())).thenReturn(actor());
    }

    @Test
    void createClientWithWriteScopeReturnsCreatedAndLocationHeader() {
        UUID generatedClientId = UUID.randomUUID();
        Client sampleClient = sampleClient(generatedClientId);
        when(clientService.createClient(any(), any(), any())).thenReturn(sampleClient);

        var result = mvc.post().uri("/api/v1/clients")
            .header(CorrelationIdFilter.HEADER, "req-create-1")
            .header("X-CRM-User-Initiated", "true")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validJson())
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).hasHeader("Location", "/api/v1/clients/" + generatedClientId);
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(generatedClientId.toString());
        assertThat(result).bodyJson().extractingPath("$.firstName").asString().isEqualTo("Jane");
        assertThat(result).bodyJson().extractingPath("$.lastName").asString().isEqualTo("Tan");
        assertThat(result).bodyJson().extractingPath("$.gender").asString().isEqualTo("Female");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("INACTIVE");
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("UNVERIFIED");
    }

    @Test
    void missingAuthenticationReturnsUnauthorizedProblem() {
        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validJson())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("authentication-required");
    }

    @Test
    void readOnlyScopeReturnsForbiddenInsufficientScope() {
        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validJson())
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    @Test
    void missingRequiredFieldsReturnsBadRequestProblemWithDetails() {
        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("validation-error");
        assertThat(result).bodyJson().extractingPath("$.errors").asList().isNotEmpty();
    }

    @Test
    void duplicateConflictReturnsConflictProblem() {
        when(clientService.createClient(any(), any(), any()))
            .thenThrow(DomainException.conflict("client with this email already exists"));

        var result = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validJson())
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-conflict");
        assertThat(result).bodyJson().extractingPath("$.detail").asString().contains("email");
    }

    @Test
    void authorizedAgentRetrievesOwnProfileSuccessfully() {
        UUID clientId = UUID.randomUUID();
        Client client = sampleClient(clientId);
        when(clientService.getClient(any(), any(), any())).thenReturn(client);

        var result = mvc.get().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-read-1")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(clientId.toString());
        assertThat(result).bodyJson().extractingPath("$.firstName").asString().isEqualTo("Jane");
        assertThat(result).bodyJson().extractingPath("$.lastName").asString().isEqualTo("Tan");
        assertThat(result).bodyJson().extractingPath("$.email").asString().isEqualTo("jane.tan@example.com");
        assertThat(result).bodyJson().extractingPath("$.phoneNumber").asString().isEqualTo("+6581234567");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("INACTIVE");
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("UNVERIFIED");
    }

    @Test
    void getNonExistentOrUnownedClientReturnsNotFoundProblem() {
        UUID clientId = UUID.randomUUID();
        when(clientService.getClient(any(), any(), any())).thenThrow(DomainException.clientNotFound());

        var result = mvc.get().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-read-2")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
        assertThat(result).bodyJson().extractingPath("$.detail").asString().isEqualTo("Client was not found");
    }

    @Test
    void getClientWithWriteOnlyScopeReturnsForbidden() {
        UUID clientId = UUID.randomUUID();

        var result = mvc.get().uri("/api/v1/clients/" + clientId)
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    @Test
    void getClientWithoutAuthReturnsUnauthorized() {
        UUID clientId = UUID.randomUUID();

        var result = mvc.get().uri("/api/v1/clients/" + clientId)
            .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("authentication-required");
    }

    @Test
    void getClientWithMalformedUuidReturnsBadRequestProblem() {
        var result = mvc.get().uri("/api/v1/clients/not-a-valid-uuid")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @Test
    void listClientsReturns200WithPaginatedResults() {
        UUID clientId = UUID.randomUUID();
        Client client = sampleClient(clientId);
        org.springframework.data.domain.Page<Client> page = new org.springframework.data.domain.PageImpl<>(
            java.util.List.of(client),
            org.springframework.data.domain.PageRequest.of(0, 20),
            1
        );

        when(clientService.searchClients(any(), any(), any())).thenReturn(page);

        var result = mvc.get().uri("/api/v1/clients")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(result).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(clientId.toString());
        assertThat(result).bodyJson().extractingPath("$.page.page").asNumber().isEqualTo(0);
        assertThat(result).bodyJson().extractingPath("$.page.size").asNumber().isEqualTo(20);
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").asNumber().isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.page.totalPages").asNumber().isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.page.hasNext").asBoolean().isFalse();
        assertThat(result).bodyJson().extractingPath("$.page.hasPrevious").asBoolean().isFalse();
    }

    @Test
    void listClientsWithNegativePageReturnsBadRequest() {
        var result = mvc.get().uri("/api/v1/clients?page=-1")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @Test
    void listClientsWithZeroOrExcessiveSizeReturnsBadRequest() {
        var resultZero = mvc.get().uri("/api/v1/clients?size=0")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(resultZero).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(resultZero).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");

        var resultExcessive = mvc.get().uri("/api/v1/clients?size=101")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(resultExcessive).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(resultExcessive).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @Test
    void listClientsWithDeletedLifecycleReturnsBadRequest() {
        var result = mvc.get().uri("/api/v1/clients?lifecycle=DELETED")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @Test
    void listClientsWithUnknownLifecycleReturnsBadRequest() {
        var result = mvc.get().uri("/api/v1/clients?lifecycle=UNKNOWN_VALUE")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @Test
    void listClientsWithoutClientsReadScopeReturnsForbidden() {
        var result = mvc.get().uri("/api/v1/clients")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    @Test
    void listClientsWithoutAuthReturnsUnauthorized() {
        var result = mvc.get().uri("/api/v1/clients")
            .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("authentication-required");
    }

    @Test
    void retiredSyntheticEvidenceRouteIsUnavailable() {
        // /verify was a standalone approval and is gone as such; it now only sends the upload link (below).
        for (String suffix : List.of("/verification-evidence")) {
            var result = mvc.post().uri("/api/v1/clients/" + UUID.randomUUID() + suffix)
                .with(jwt().jwt(token -> token.subject("agent-123")
                    .claim("client_id", "test-frontend-client")
                    .claim("scope", "client-management/clients.write")))
                .exchange();
            assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void updateClientWithWriteScopeReturnsOk() {
        UUID clientId = UUID.randomUUID();
        Client sampleClient = sampleClient(clientId);
        when(clientService.updateClient(any(), any(), any())).thenReturn(sampleClient);

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .header(CorrelationIdFilter.HEADER, "req-update-1")
            .header("X-CRM-User-Initiated", "true")
            .contentType(MediaType.APPLICATION_JSON)
            .content(updateJson(0L))
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(clientId.toString());
        assertThat(result).bodyJson().extractingPath("$.firstName").asString().isEqualTo("Jane");
    }

    @Test
    void updateClientWithoutWriteScopeReturnsForbiddenInsufficientScope() {
        UUID clientId = UUID.randomUUID();

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(updateJson(0L))
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    @Test
    void updateClientWithoutAuthReturnsUnauthorized() {
        UUID clientId = UUID.randomUUID();

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(updateJson(0L))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("authentication-required");
    }

    @Test
    void updateClientStaleVersionReturnsConflict() {
        UUID clientId = UUID.randomUUID();
        when(clientService.updateClient(any(), any(), any())).thenThrow(DomainException.staleVersion());

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(updateJson(99L))
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("stale-version");
    }

    @Test
    void updateClientConflictReturnsConflict() {
        UUID clientId = UUID.randomUUID();
        when(clientService.updateClient(any(), any(), any())).thenThrow(DomainException.conflict("client with this email already exists in legal entity"));

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(updateJson(0L))
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-conflict");
    }

    @Test
    void updateClientNotFoundReturnsNotFound() {
        UUID clientId = UUID.randomUUID();
        when(clientService.updateClient(any(), any(), any())).thenThrow(DomainException.clientNotFound());

        var result = mvc.put().uri("/api/v1/clients/" + clientId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(updateJson(0L))
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
    }

    private String updateJson(long version) {
        return """
            {
              "recordVersion": %d,
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"
            }
            """.formatted(version);
    }

    private String validJson() {
        return """
            {
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "jane.tan@example.com",
              "phoneNumber": "+6581234567",
              "address": "10 Marina Boulevard",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983",
              "nric": "S1234567D"
            }
            """;
    }

    @Test
    void deleteClient_unauthenticated_returns401() {
        UUID clientId = UUID.randomUUID();
        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId).exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void deleteClient_insufficientScope_returns403() {
        UUID clientId = UUID.randomUUID();
        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .with(agentJwt("client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void deleteClient_success_returns204NoContent() {
        UUID clientId = UUID.randomUUID();

        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .with(agentJwt("client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
    }

    @Test
    void deleteClient_notFound_returns404() {
        UUID clientId = UUID.randomUUID();
        org.mockito.Mockito.doThrow(DomainException.clientNotFound())
            .when(clientService).deleteClient(any(), any(), any());

        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .with(agentJwt("client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/client-not-found");
    }

    @Test
    void deleteClient_conflict_returns409() {
        UUID clientId = UUID.randomUUID();
        org.mockito.Mockito.doThrow(DomainException.conflict("Client has active accounts"))
            .when(clientService).deleteClient(any(), any(), any());

        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .with(agentJwt("client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/resource-conflict");
    }

    @Test
    void deleteClient_dependencyUnavailable_returns503() {
        UUID clientId = UUID.randomUUID();
        org.mockito.Mockito.doThrow(new DependencyUnavailableException("Account Management"))
            .when(clientService).deleteClient(any(), any(), any());

        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .with(agentJwt("client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/dependency-unavailable");
    }

    @Test
    void getClientActivity_success_returns200WithPaginatedActivities() {
        UUID clientId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary summary =
            new com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary(
                eventId,
                clientId,
                AGENT_USER_ID.toString(),
                com.scrooge.crm.clientmanagement.domain.audit.AuditAction.CREATE,
                com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome.SUCCESS,
                NOW,
                "test-corr-id"
            );

        org.springframework.data.domain.Page<com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary> activityPage =
            new org.springframework.data.domain.PageImpl<>(
                List.of(summary),
                org.springframework.data.domain.PageRequest.of(0, 20),
                1
            );

        when(clientService.getClientActivity(eq(clientId), any(), any(), any()))
            .thenReturn(activityPage);

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity?page=0&size=20", clientId)
            .with(agentJwt("client-management/clients.read"))
            .header("X-Correlation-ID", "test-corr-id")
            .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items[0].eventId").asString().isEqualTo(eventId.toString());
        assertThat(result).bodyJson().extractingPath("$.items[0].clientId").asString().isEqualTo(clientId.toString());
        assertThat(result).bodyJson().extractingPath("$.items[0].action").asString().isEqualTo("CREATE");
        assertThat(result).bodyJson().extractingPath("$.items[0].outcome").asString().isEqualTo("SUCCESS");
        assertThat(result).bodyJson().extractingPath("$.items[0].description").asString().isEqualTo("Created client profile");
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").asNumber().isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.page.page").asNumber().isEqualTo(0);
        assertThat(result).bodyJson().extractingPath("$.page.size").asNumber().isEqualTo(20);
    }

    @Test
    void getClientActivity_notFound_returns404() {
        UUID clientId = UUID.randomUUID();
        when(clientService.getClientActivity(any(), any(), any(), any()))
            .thenThrow(DomainException.clientNotFound());

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity", clientId)
            .with(agentJwt("client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/client-not-found");
    }

    @Test
    void getClientActivity_dependencyUnavailable_returns503() {
        UUID clientId = UUID.randomUUID();
        when(clientService.getClientActivity(any(), any(), any(), any()))
            .thenThrow(new DependencyUnavailableException("Shared audit store"));

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity", clientId)
            .with(agentJwt("client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/dependency-unavailable");
    }

    @Test
    void getClientActivity_wrongScope_returns403() {
        UUID clientId = UUID.randomUUID();

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity", clientId)
            .with(agentJwt("wrong-scope"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void getClientActivity_invalidPage_returns400() {
        UUID clientId = UUID.randomUUID();

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity?page=-1", clientId)
            .with(agentJwt("client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/malformed-request");
    }

    private RequestPostProcessor agentJwt(String scope) {
        return jwt().jwt(token -> token
            .subject("agent-123")
            .claim("client_id", "test-frontend-client")
            .claim("scope", scope));
    }

    private Actor actor() {
        return new Actor(
            "agent-123",
            "refresh-family-123",
            NOW.minusSeconds(60),
            "test-frontend-client",
            Set.of("client-management/clients.write"),
            AGENT_USER_ID,
            LEGAL_ENTITY_ID
        );
    }

    @Test
    void createVerificationLinkSuccess() {
        UUID clientId = UUID.randomUUID();
        when(onboardingService.createAndSendMagicLink(eq(clientId), any(), eq("test-corr-id")))
            .thenReturn("sample-raw-token-12345");

        var result = mvc.post().uri("/api/v1/clients/{clientId}/verification-link", clientId)
            .with(agentJwt("client-management/clients.write"))
            .header(CorrelationIdFilter.HEADER, "test-corr-id")
            .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.token").asString().isEqualTo("sample-raw-token-12345");
        assertThat(result).bodyJson().extractingPath("$.verificationUrl").asString().isEqualTo("/api/v1/public/onboarding/sample-raw-token-12345");
    }

    @Test
    void verifyIsTheVerificationLinkUnderTheBriefsName() {
        UUID clientId = UUID.randomUUID();
        when(onboardingService.createAndSendMagicLink(eq(clientId), any(), eq("verify-corr-id")))
            .thenReturn("sample-raw-token-67890");

        var result = mvc.post().uri("/api/v1/clients/{clientId}/verify", clientId)
            .with(agentJwt("client-management/clients.write"))
            .header(CorrelationIdFilter.HEADER, "verify-corr-id")
            .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.token").asString().isEqualTo("sample-raw-token-67890");
        assertThat(result).bodyJson().extractingPath("$.verificationUrl").asString()
            .isEqualTo("/api/v1/public/onboarding/sample-raw-token-67890");
    }

    @Test
    void verifyNeedsTheWriteScope() {
        var result = mvc.post().uri("/api/v1/clients/{clientId}/verify", UUID.randomUUID())
            .with(agentJwt("client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        verifyNoInteractions(onboardingService);
    }

    @Test
    void getClientDocumentsSuccess() {
        UUID clientId = UUID.randomUUID();
        ClientDocument doc = new ClientDocument(
            UUID.randomUUID(), clientId, "ID_DOCUMENT", "passport.pdf", "application/pdf", 1024, "key1", "READ", "{\"kind\":\"PASSPORT\"}", "{\"autoApproved\":true}", NOW
        );
        when(onboardingService.getClientDocuments(eq(clientId), any()))
            .thenReturn(List.of(doc));
        when(onboardingService.generatePresignedDownloadUrl(eq("key1"), any()))
            .thenReturn("https://s3.example.com/presigned-url");

        var result = mvc.get().uri("/api/v1/clients/{clientId}/documents", clientId)
            .with(agentJwt("client-management/clients.read"))
            .header(CorrelationIdFilter.HEADER, "test-corr-id")
            .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$[0].documentType").asString().isEqualTo("ID_DOCUMENT");
        assertThat(result).bodyJson().extractingPath("$[0].downloadUrl").asString().isEqualTo("https://s3.example.com/presigned-url");
    }

    private Client sampleClient(UUID clientId) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"),
            new PersonName("Tan"),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress("jane.tan@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        return Client.create(new ClientId(clientId), LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), profile, NOW);
    }
}
