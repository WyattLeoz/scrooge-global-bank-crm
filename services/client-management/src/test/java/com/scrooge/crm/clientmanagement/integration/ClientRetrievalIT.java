package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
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
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import com.scrooge.crm.clientmanagement.domain.client.VerificationStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
class ClientRetrievalIT {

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
    ClientRetrievalIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.clients = clients;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void setupMocksAndDatabase() {
        jdbc.update("DELETE FROM audit_outbox");
        jdbc.update("DELETE FROM email_outbox");
        jdbc.update("DELETE FROM authorization_audit_outbox");
        truncateAppendOnlyTables();
        clients.deleteAll();

        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true,
            AGENT_USER_ID,
            UserRole.AGENT,
            UserAccountStatus.ACTIVE,
            null,
            Instant.parse("2026-09-18T06:00:00Z")
        ));
    }

    @Test
    void owningAgentRetrievesClientProfileSuccessfullyWithAuditAndNoEmail() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        var result = mvc.get().uri("/api/v1/clients/" + clientId)
            .header("X-Correlation-ID", "req-read-owner")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(clientId.toString());
        assertThat(result).bodyJson().extractingPath("$.firstName").asString().isEqualTo("Jane");
        assertThat(result).bodyJson().extractingPath("$.lastName").asString().isEqualTo("Tan");
        assertThat(result).bodyJson().extractingPath("$.email").asString().isEqualTo("jane.tan@example.com");
        assertThat(result).bodyJson().extractingPath("$.phoneNumber").asString().isEqualTo("+6581234567");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("INACTIVE");
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("UNVERIFIED");

        // Verify read audit event and outbox entry
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("audit_outbox")).isEqualTo(1);
        String auditAction = jdbc.queryForObject("SELECT action FROM audit_event", String.class);
        assertThat(auditAction).isEqualTo("READ");
        String auditOutcome = jdbc.queryForObject("SELECT outcome FROM audit_event", String.class);
        assertThat(auditOutcome).isEqualTo("SUCCESS");
        String auditActorId = jdbc.queryForObject("SELECT actor_id FROM audit_event", String.class);
        assertThat(auditActorId).isEqualTo(AGENT_USER_ID.toString());
        UUID auditClientId = jdbc.queryForObject("SELECT client_id FROM audit_event", UUID.class);
        assertThat(auditClientId).isEqualTo(clientId);

        byte[] auditCiphertext = jdbc.queryForObject("SELECT encrypted_change_data FROM audit_event", byte[].class);
        assertThat(auditCiphertext).isNotEmpty();

        // Verify NO email event or outbox entry is queued for reads
        assertThat(count("email_event")).isZero();
        assertThat(count("email_outbox")).isZero();
        assertThat(count("email_recipient")).isZero();
    }

    @Test
    void unverifiedAndInactiveClientIsReadableByOwningAgentForFollowUp() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        var result = mvc.get().uri("/api/v1/clients/" + clientId)
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("UNVERIFIED");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("INACTIVE");
    }

    @Test
    void otherAgentInSameLegalEntityReceives404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        var result = mvc.get().uri("/api/v1/clients/" + clientId)
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
        assertThat(result).bodyJson().extractingPath("$.detail").asString().isEqualTo("Client was not found");
        assertThat(count("audit_outbox")).isZero();
    }

    @Test
    void softDeletedClientReceives404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.DELETED, VerificationStatus.APPROVED);

        var result = mvc.get().uri("/api/v1/clients/" + clientId)
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
        assertThat(count("audit_outbox")).isZero();
    }

    @Test
    void nonExistentClientIdReceives404NotFound() {
        UUID nonExistentId = UUID.randomUUID();

        var result = mvc.get().uri("/api/v1/clients/" + nonExistentId)
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
        assertThat(count("audit_outbox")).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"ADMIN", "ROOT_ADMIN"})
    void administratorReadsAnotherAgentsClientWithReadAudit(UserRole role) {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true,
            AGENT_USER_ID,
            role,
            UserAccountStatus.ACTIVE,
            null,
            Instant.parse("2026-09-18T06:00:00Z")
        ));

        UUID clientId = UUID.randomUUID();
        persistClient(clientId, OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        var result = mvc.get().uri("/api/v1/clients/" + clientId)
            .with(agentAuth("admin-user", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(clientId.toString());
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("audit_outbox")).isEqualTo(1);
        assertThat(count("authorization_audit_event")).isZero();
        assertThat(count("authorization_audit_outbox")).isZero();
    }

    @Test
    void requestWithoutClientsReadScopeReturns403Forbidden() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        var result = mvc.get().uri("/api/v1/clients/" + clientId)
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    private Client persistClient(UUID clientId, String owningAgentId, String legalEntityId, ClientLifecycle lifecycle, VerificationStatus status) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"),
            new PersonName("Tan"),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress("jane.tan@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        Instant now = Instant.parse("2026-09-18T10:00:00Z");
        Client client = Client.create(new ClientId(clientId), legalEntityId, owningAgentId, profile, now);
        client = clients.saveAndFlush(client);
        if (lifecycle == ClientLifecycle.DELETED) {
            jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = NOW() WHERE client_id = ?", clientId);
        } else if (lifecycle == ClientLifecycle.ACTIVE) {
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

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return value == null ? 0 : value;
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