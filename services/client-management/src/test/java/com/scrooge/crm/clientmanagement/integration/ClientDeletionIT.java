package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.domain.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.AccountManagementPort;
import com.scrooge.crm.clientmanagement.domain.AccountSummary;
import com.scrooge.crm.clientmanagement.domain.Actor;
import com.scrooge.crm.clientmanagement.domain.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.Client;
import com.scrooge.crm.clientmanagement.domain.ClientId;
import com.scrooge.crm.clientmanagement.domain.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.ClientConflictException;
import com.scrooge.crm.clientmanagement.domain.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.ClientReservationService;
import com.scrooge.crm.clientmanagement.domain.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.Gender;
import com.scrooge.crm.clientmanagement.domain.PersonName;
import com.scrooge.crm.clientmanagement.domain.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.UserRole;
import com.scrooge.crm.clientmanagement.domain.VerificationStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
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
class ClientDeletionIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID OTHER_AGENT_USER_ID = UUID.fromString("9e7759cc-9b26-5c55-ab93-db6e9e45cfc2");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    @MockitoBean
    private AccountManagementPort accountManagementPort;

    private final MockMvcTester mvc;
    private final ClientRepository clients;
    private final JdbcTemplate jdbc;
    private final ClientReservationService reservations;

    @Autowired
    ClientDeletionIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc,
        ClientReservationService reservations) {
        this.mvc = mvc;
        this.clients = clients;
        this.jdbc = jdbc;
        this.reservations = reservations;
    }

    @BeforeEach
    void setupDatabase() {
        jdbc.update("DELETE FROM client_lifecycle_reservation");
        jdbc.update("DELETE FROM audit_outbox");
        jdbc.update("DELETE FROM email_outbox");
        jdbc.update("DELETE FROM authorization_audit_outbox");
        truncateAppendOnlyTables();
        clients.deleteAll();

        when(authorizationPort.check(any(AuthorizationCheck.class))).thenAnswer(invocation -> {
            AuthorizationCheck check = invocation.getArgument(0);
            UUID userId = "other-agent".equals(check.subject()) ? OTHER_AGENT_USER_ID : AGENT_USER_ID;
            return new AuthorizationDecision(
                true,
                userId,
                UserRole.AGENT,
                UserAccountStatus.ACTIVE,
                null,
                Instant.now()
            );
        });
    }

    @Test
    void successfulSoftDelete_setsDeletedLifecycleAndAppendsOutboxEvents() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        when(accountManagementPort.getAccountSummary(clientId, LEGAL_ENTITY_ID))
            .thenReturn(new AccountSummary(clientId, 0));

        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .header(CorrelationIdFilter.HEADER, "corr-del-it-1")
            .header("X-CRM-User-Initiated", "true")
            .with(agentAuth("agent-user", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NO_CONTENT);

        // Verify client row in database
        Client deleted = clients.findByClientId(clientId).orElseThrow();
        assertThat(deleted.lifecycle()).isEqualTo(ClientLifecycle.DELETED);
        assertThat(deleted.deletedAt()).isNotNull();

        // Verify audit outbox
        Integer auditCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_outbox o JOIN audit_event e ON e.event_id = o.event_id "
                + "WHERE e.client_id = ? AND e.action = 'DELETE'",
            Integer.class,
            clientId
        );
        assertThat(auditCount).isEqualTo(1);

        // Verify email outbox
        Integer emailCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM email_outbox o JOIN email_event e ON e.event_id = o.event_id "
                + "WHERE e.client_id = ? AND e.event_type = 'CLIENT_DELETED'",
            Integer.class,
            clientId
        );
        assertThat(emailCount).isEqualTo(1);

        // Subsequent GET returns 404
        var getResult = mvc.get().uri("/api/v1/clients/{clientId}", clientId)
            .with(agentAuth("agent-user", "client-management/clients.read"))
            .exchange();
        assertThat(getResult).hasStatus(HttpStatus.NOT_FOUND);

        // Subsequent search excludes deleted client
        var searchResult = mvc.get().uri("/api/v1/clients")
            .with(agentAuth("agent-user", "client-management/clients.read"))
            .exchange();
        assertThat(searchResult).hasStatus(HttpStatus.OK);
        assertThat(searchResult).bodyJson().extractingPath("$.items").asArray().isEmpty();
    }

    @Test
    void inFlightReservation_blocksDeletionWith409Conflict() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        // Insert active unexpired reservation
        jdbc.update(
            """
            INSERT INTO client_lifecycle_reservation
            (reservation_id, client_id, legal_entity_id, requesting_actor_id, idempotency_key, status, lease_duration_seconds, created_at, expires_at, updated_at, record_version)
            VALUES (?, ?, ?, ?, ?, 'ACQUIRED', 30, NOW(), NOW() + INTERVAL '30 seconds', NOW(), 0)
            """,
            UUID.randomUUID(), clientId, LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), "idem-test-del"
        );

        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .header("X-CRM-User-Initiated", "true")
            .with(agentAuth("agent-user", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/resource-conflict");
        assertThat(result).bodyJson().extractingPath("$.detail").asString()
            .contains("reservation");

        Client client = clients.findByClientId(clientId).orElseThrow();
        assertThat(client.lifecycle()).isEqualTo(ClientLifecycle.ACTIVE);
    }

    @Test
    void activeAccounts_blocksDeletionWith409Conflict() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        when(accountManagementPort.getAccountSummary(clientId, LEGAL_ENTITY_ID))
            .thenReturn(new AccountSummary(clientId, 2));

        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .header("X-CRM-User-Initiated", "true")
            .with(agentAuth("agent-user", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/resource-conflict");
        assertThat(result).bodyJson().extractingPath("$.detail").asString()
            .contains("active accounts");

        Client client = clients.findByClientId(clientId).orElseThrow();
        assertThat(client.lifecycle()).isEqualTo(ClientLifecycle.ACTIVE);
    }

    @Test
    void dependencyUnavailable_returns503_clientRemainsActive() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        when(accountManagementPort.getAccountSummary(clientId, LEGAL_ENTITY_ID))
            .thenThrow(new DependencyUnavailableException("Account Management"));

        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .header("X-CRM-User-Initiated", "true")
            .with(agentAuth("agent-user", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/dependency-unavailable");

        Client client = clients.findByClientId(clientId).orElseThrow();
        assertThat(client.lifecycle()).isEqualTo(ClientLifecycle.ACTIVE);
    }

    @Test
    void duplicateDelete_returns404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        when(accountManagementPort.getAccountSummary(clientId, LEGAL_ENTITY_ID))
            .thenReturn(new AccountSummary(clientId, 0));

        // First delete -> 204
        var firstResult = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .header("X-CRM-User-Initiated", "true")
            .with(agentAuth("agent-user", "client-management/clients.write"))
            .exchange();
        assertThat(firstResult).hasStatus(HttpStatus.NO_CONTENT);

        // Second delete -> 404 (anti-enumeration)
        var secondResult = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .header("X-CRM-User-Initiated", "true")
            .with(agentAuth("agent-user", "client-management/clients.write"))
            .exchange();
        assertThat(secondResult).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(secondResult).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/client-not-found");
    }

    @Test
    void wrongOwningAgent_returns404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        var result = mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
            .header("X-CRM-User-Initiated", "true")
            .with(agentAuth("other-agent", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/client-not-found");

        Client client = clients.findByClientId(clientId).orElseThrow();
        assertThat(client.lifecycle()).isEqualTo(ClientLifecycle.ACTIVE);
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

    private RequestPostProcessor agentAuth(String subject, String scope) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity(
                subject,
                "jti-" + subject,
                Instant.parse("2026-09-18T06:00:00Z"),
                "test-frontend-client",
                Set.of(scope)
            ),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_" + scope))
        ));
    }

    /**
     * The Account creation/Client deletion race (CPM08/CPM21/CPM25): a reservation attempted while
     * a deletion is between its guards and its soft-delete must not leave a deleted client with an
     * acquired reservation, or Account could commit an account for a client that no longer exists.
     */
    @Test
    void reservationRacingAnInFlightDeletion_neverLeavesADeletedClientReserved() throws Exception {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);
        CountDownLatch deletionPastGuards = new CountDownLatch(1);
        CountDownLatch releaseDeletion = new CountDownLatch(1);
        when(accountManagementPort.getAccountSummary(clientId, LEGAL_ENTITY_ID)).thenAnswer(invocation -> {
            deletionPastGuards.countDown();
            releaseDeletion.await(10, TimeUnit.SECONDS);
            return new AccountSummary(clientId, 0);
        });

        CompletableFuture<HttpStatus> deletion = CompletableFuture.supplyAsync(() -> HttpStatus.valueOf(
            mvc.delete().uri("/api/v1/clients/{clientId}", clientId)
                .header("X-CRM-User-Initiated", "true")
                .with(agentAuth("agent-user", "client-management/clients.write"))
                .exchange().getResponse().getStatus()));
        assertThat(deletionPastGuards.await(10, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Void> reservation = CompletableFuture.runAsync(() -> reservations.acquireReservation(
            clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, 30, "idem-race-" + clientId));
        Thread.sleep(500);
        releaseDeletion.countDown();

        assertThat(deletion.get(10, TimeUnit.SECONDS)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(reservation).failsWithin(10, TimeUnit.SECONDS)
            .withThrowableOfType(java.util.concurrent.ExecutionException.class)
            .withCauseInstanceOf(ClientConflictException.class);
        Integer acquired = jdbc.queryForObject(
            "SELECT COUNT(*) FROM client_lifecycle_reservation WHERE client_id = ? AND status = 'ACQUIRED'",
            Integer.class, clientId);
        assertThat(acquired).isZero();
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
