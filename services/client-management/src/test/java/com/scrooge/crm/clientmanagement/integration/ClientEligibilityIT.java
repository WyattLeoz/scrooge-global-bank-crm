package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.client.VerificationStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class ClientEligibilityIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID OTHER_AGENT_USER_ID = UUID.fromString("9e7759cc-9b26-5c55-ab93-db6e9e45cfc2");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    private final MockMvcTester mvc;
    private final ClientRepository clients;
    private final JdbcTemplate jdbc;

    @Autowired
    ClientEligibilityIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.clients = clients;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void setupDatabase() {
        jdbc.update("DELETE FROM audit_outbox");
        jdbc.update("DELETE FROM email_outbox");
        jdbc.update("DELETE FROM authorization_audit_outbox");
        truncateAppendOnlyTables();
        clients.deleteAll();
    }

    @Test
    void eligibleClientReturns200WithZeroPii() throws Exception {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .header(CorrelationIdFilter.HEADER, "corr-elig-it-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.eligible").asBoolean().isTrue();
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(clientId.toString());
        assertThat(result).bodyJson().extractingPath("$.legalEntityId").asString().isEqualTo(LEGAL_ENTITY_ID);
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("ACTIVE");
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("APPROVED");
        assertThat(result).bodyJson().extractingPath("$.reason").isNull();
        assertThat(result).bodyJson().extractingPath("$.checkedAt").asString().isNotBlank();

        // Strict assertion: zero PII in the response body
        String responseBody = result.getResponse().getContentAsString();
        assertThat(responseBody).doesNotContain("firstName");
        assertThat(responseBody).doesNotContain("lastName");
        assertThat(responseBody).doesNotContain("email");
        assertThat(responseBody).doesNotContain("phone");
        assertThat(responseBody).doesNotContain("address");
        assertThat(responseBody).doesNotContain("city");
        assertThat(responseBody).doesNotContain("nric");
    }

    @Test
    void unverifiedClientReturns200WithEligibleFalse() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .header(CorrelationIdFilter.HEADER, "corr-elig-it-2")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.eligible").asBoolean().isFalse();
        assertThat(result).bodyJson().extractingPath("$.reason").asString().isEqualTo("CLIENT_INACTIVE");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("INACTIVE");
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("UNVERIFIED");
    }

    @Test
    void wrongOwnerReturns200WithEligibleFalseAndNoLifecycleLeak() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.eligible").asBoolean().isFalse();
        assertThat(result).bodyJson().extractingPath("$.reason").asString().isEqualTo("OWNERSHIP_MISMATCH");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").isNull();
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").isNull();
    }

    @Test
    void wrongLegalEntityReturns200WithEligibleFalseAndNoLifecycleLeak() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), "OTHER-ENTITY", ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.eligible").asBoolean().isFalse();
        assertThat(result).bodyJson().extractingPath("$.reason").asString().isEqualTo("ENTITY_MISMATCH");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").isNull();
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").isNull();
    }

    @Test
    void softDeletedClientReturns200WithEligibleFalseAndDeletedReason() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.DELETED, VerificationStatus.APPROVED);

        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.eligible").asBoolean().isFalse();
        assertThat(result).bodyJson().extractingPath("$.reason").asString().isEqualTo("CLIENT_DELETED");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("DELETED");
    }

    @Test
    void clientNotFoundReturns200WithEligibleFalse() {
        UUID clientId = UUID.randomUUID();
        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.eligible").asBoolean().isFalse();
        assertThat(result).bodyJson().extractingPath("$.reason").asString().isEqualTo("CLIENT_NOT_FOUND");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").isNull();
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").isNull();
    }

    @Test
    void missingInternalScopeReturns403Forbidden() {
        UUID clientId = UUID.randomUUID();
        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        var result = mvc.post().uri("/internal/v1/client-eligibility-checks")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/insufficient-scope");
    }

    private Client persistClient(
        UUID clientId,
        String owningAgentId,
        String legalEntityId,
        ClientLifecycle lifecycle,
        VerificationStatus verificationStatus
    ) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"),
            new PersonName("Tan"),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        Instant now = Instant.parse("2026-09-18T10:00:00Z");
        Client client = Client.create(new ClientId(clientId), legalEntityId, owningAgentId, profile, now);
        client = clients.saveAndFlush(client);
        if (lifecycle == ClientLifecycle.DELETED) {
            jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = NOW() WHERE client_id = ?", clientId);
        } else if (lifecycle == ClientLifecycle.ACTIVE && verificationStatus == VerificationStatus.APPROVED) {
            jdbc.update("UPDATE client SET lifecycle = 'ACTIVE', verification_status = 'APPROVED', verified_by = ?, verified_at = NOW(), verified_profile_version = 0 WHERE client_id = ?", owningAgentId, clientId);
        }
        return clients.findById(client.recordId()).orElse(client);
    }

    private RequestPostProcessor machineAuth(String scope) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity(
                "account-service-m2m",
                "jti-m2m-token",
                Instant.parse("2026-09-18T06:00:00Z"),
                "test-account-service-client",
                Set.of(scope)
            ),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_" + scope))
        ));
    }

    private String validJson(UUID clientId, String requestingActorId, String legalEntityId) {
        return """
            {
              "clientId": "%s",
              "requestingActorId": "%s",
              "legalEntityId": "%s"
            }
            """.formatted(clientId, requestingActorId, legalEntityId);
    }

    private void truncateAppendOnlyTables() {
        jdbc.execute("ALTER TABLE audit_event DISABLE TRIGGER audit_event_append_only");
        jdbc.execute("ALTER TABLE email_recipient DISABLE TRIGGER email_recipient_append_only");
        jdbc.execute("ALTER TABLE email_event DISABLE TRIGGER email_event_append_only");
        jdbc.execute("ALTER TABLE authorization_audit_event DISABLE TRIGGER authorization_audit_event_append_only");
        try {
            jdbc.execute("TRUNCATE TABLE audit_event, email_recipient, email_event, authorization_audit_event CASCADE");
        } finally {
            jdbc.execute("ALTER TABLE audit_event ENABLE TRIGGER audit_event_append_only");
            jdbc.execute("ALTER TABLE email_recipient ENABLE TRIGGER email_recipient_append_only");
            jdbc.execute("ALTER TABLE email_event ENABLE TRIGGER email_event_append_only");
            jdbc.execute("ALTER TABLE authorization_audit_event ENABLE TRIGGER authorization_audit_event_append_only");
        }
    }
}
