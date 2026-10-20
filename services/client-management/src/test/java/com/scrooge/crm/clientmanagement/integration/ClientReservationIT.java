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
class ClientReservationIT {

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
    ClientReservationIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.clients = clients;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void setupDatabase() {
        jdbc.update("DELETE FROM client_lifecycle_reservation");
        jdbc.update("DELETE FROM audit_outbox");
        jdbc.update("DELETE FROM email_outbox");
        jdbc.update("DELETE FROM authorization_audit_outbox");
        truncateAppendOnlyTables();
        clients.deleteAll();
    }

    @Test
    void acquireReservation_success_andIdempotencyReplay() throws Exception {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        String idempotencyKey = "test-idem-key-" + UUID.randomUUID();
        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, 30);

        // 1. Initial acquire -> 201 Created
        var result1 = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .header("Idempotency-Key", idempotencyKey)
            .header(CorrelationIdFilter.HEADER, "corr-res-it-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(result1).hasStatus(HttpStatus.CREATED);
        assertThat(result1).bodyJson().extractingPath("$.status").asString().isEqualTo("ACQUIRED");
        assertThat(result1).bodyJson().extractingPath("$.clientId").asString().isEqualTo(clientId.toString());
        assertThat(result1).bodyJson().extractingPath("$.legalEntityId").asString().isEqualTo(LEGAL_ENTITY_ID);

        String location = result1.getResponse().getHeader("Location");
        assertThat(location).startsWith("/internal/v1/client-lifecycle-reservations/");
        String reservationId = location.substring("/internal/v1/client-lifecycle-reservations/".length());
        assertThat(result1).bodyJson().extractingPath("$.reservationId").asString().isEqualTo(reservationId);

        // Strict zero PII check
        String content = result1.getResponse().getContentAsString();
        assertThat(content).doesNotContain("firstName");
        assertThat(content).doesNotContain("lastName");
        assertThat(content).doesNotContain("email");
        assertThat(content).doesNotContain("phone");
        assertThat(content).doesNotContain("address");

        // 2. Idempotent replay -> 201 Created with same reservationId
        var result2 = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .header("Idempotency-Key", idempotencyKey)
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(result2).hasStatus(HttpStatus.CREATED);
        assertThat(result2).bodyJson().extractingPath("$.reservationId").asString().isEqualTo(reservationId);
        assertThat(result2).bodyJson().extractingPath("$.status").asString().isEqualTo("ACQUIRED");
    }

    @Test
    void acquireReservation_unapprovedClient_returns409Conflict() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        String idempotencyKey = "test-idem-unapproved-" + UUID.randomUUID();
        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, 30);

        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .header("Idempotency-Key", idempotencyKey)
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/resource-conflict");
    }

    @Test
    void commitReservation_success() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        String idempotencyKey = "test-idem-commit-" + UUID.randomUUID();
        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, 30);

        var acquireResult = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .header("Idempotency-Key", idempotencyKey)
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(acquireResult).hasStatus(HttpStatus.CREATED);
        String location = acquireResult.getResponse().getHeader("Location");
        String reservationId = location.substring("/internal/v1/client-lifecycle-reservations/".length());

        // Commit reservation
        var commitResult = mvc.post().uri("/internal/v1/client-lifecycle-reservations/{id}/commit", reservationId)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(commitResult).hasStatus(HttpStatus.OK);
        assertThat(commitResult).bodyJson().extractingPath("$.reservationId").asString().isEqualTo(reservationId);
        assertThat(commitResult).bodyJson().extractingPath("$.status").asString().isEqualTo("COMMITTED");
    }

    @Test
    void releaseReservation_success() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        String idempotencyKey = "test-idem-release-" + UUID.randomUUID();
        String requestJson = validJson(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, 30);

        var acquireResult = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .header("Idempotency-Key", idempotencyKey)
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(acquireResult).hasStatus(HttpStatus.CREATED);
        String location = acquireResult.getResponse().getHeader("Location");
        String reservationId = location.substring("/internal/v1/client-lifecycle-reservations/".length());

        // Release reservation
        String releaseJson = """
            {
              "reason": "ACCOUNT_REGISTRATION_CANCELLED"
            }
            """;

        var releaseResult = mvc.post().uri("/internal/v1/client-lifecycle-reservations/{id}/release", reservationId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(releaseJson)
            .with(machineAuth("client-management/internal.access"))
            .exchange();

        assertThat(releaseResult).hasStatus(HttpStatus.OK);
        assertThat(releaseResult).bodyJson().extractingPath("$.reservationId").asString().isEqualTo(reservationId);
        assertThat(releaseResult).bodyJson().extractingPath("$.status").asString().isEqualTo("RELEASED");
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

    private String validJson(UUID clientId, String requestingActorId, String legalEntityId, int leaseDuration) {
        return """
            {
              "clientId": "%s",
              "requestingActorId": "%s",
              "legalEntityId": "%s",
              "leaseDurationSeconds": %d
            }
            """.formatted(clientId, requestingActorId, legalEntityId, leaseDuration);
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
