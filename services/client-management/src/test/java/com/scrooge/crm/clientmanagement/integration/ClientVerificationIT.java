package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.domain.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.Client;
import com.scrooge.crm.clientmanagement.domain.ClientId;
import com.scrooge.crm.clientmanagement.domain.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.CurrentUserAuthorizationPort;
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
class ClientVerificationIT {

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
    ClientVerificationIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc) {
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
    void validTransitionFromInactiveUnverifiedToActiveApproved() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        var result = mvc.post().uri("/api/v1/clients/" + clientId + "/verify")
            .header(CorrelationIdFilter.HEADER, "req-verify-valid")
            .header("X-CRM-User-Initiated", "true")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"expectedVersion\": 0}")
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(clientId.toString());
        assertThat(result).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("APPROVED");
        assertThat(result).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("ACTIVE");

        // Verify DB state
        Client updated = clients.findByLegalEntityIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID,
            clientId,
            ClientLifecycle.DELETED
        ).orElseThrow();
        assertThat(updated.verificationStatus()).isEqualTo(VerificationStatus.APPROVED);
        assertThat(updated.lifecycle()).isEqualTo(ClientLifecycle.ACTIVE);
        assertThat(updated.verifiedBy()).isEqualTo(AGENT_USER_ID.toString());
        assertThat(updated.verifiedAt()).isNotNull();
        assertThat(updated.verifiedProfileVersion()).isEqualTo(0L);

        // Verify outbox and audit events
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("audit_outbox")).isEqualTo(1);
        String auditAction = jdbc.queryForObject("SELECT action FROM audit_event", String.class);
        assertThat(auditAction).isEqualTo("VERIFY");
        String auditOutcome = jdbc.queryForObject("SELECT outcome FROM audit_event", String.class);
        assertThat(auditOutcome).isEqualTo("SUCCESS");

        assertThat(count("email_event")).isEqualTo(1);
        assertThat(count("email_recipient")).isEqualTo(1);
        assertThat(count("email_outbox")).isEqualTo(1);
        String emailEventType = jdbc.queryForObject("SELECT event_type FROM email_event", String.class);
        assertThat(emailEventType).isEqualTo("VERIFICATION_CHANGED");
    }

    @Test
    void duplicateVerificationCommandIsIdempotentNoOp() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        // First verification
        var firstResult = mvc.post().uri("/api/v1/clients/" + clientId + "/verify")
            .header(CorrelationIdFilter.HEADER, "req-verify-dup-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"expectedVersion\": 0}")
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();
        assertThat(firstResult).hasStatus(HttpStatus.OK);
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);

        // Second verification (duplicate command)
        var secondResult = mvc.post().uri("/api/v1/clients/" + clientId + "/verify")
            .header(CorrelationIdFilter.HEADER, "req-verify-dup-2")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"expectedVersion\": 0}")
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();
        assertThat(secondResult).hasStatus(HttpStatus.OK);
        assertThat(secondResult).bodyJson().extractingPath("$.verificationStatus").asString().isEqualTo("APPROVED");
        assertThat(secondResult).bodyJson().extractingPath("$.lifecycle").asString().isEqualTo("ACTIVE");

        // Outbox counts MUST remain unchanged
        assertThat(count("audit_event")).isEqualTo(1);
        assertThat(count("audit_outbox")).isEqualTo(1);
        assertThat(count("email_event")).isEqualTo(1);
        assertThat(count("email_outbox")).isEqualTo(1);
    }

    @Test
    void staleProfileVersionReturns409Conflict() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        var result = mvc.post().uri("/api/v1/clients/" + clientId + "/verify")
            .header(CorrelationIdFilter.HEADER, "req-verify-stale")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"expectedVersion\": 99}")
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("stale-version");
        assertThat(count("audit_event")).isZero();
        assertThat(count("email_event")).isZero();
    }

    @Test
    void wrongOwnerReturns404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        var result = mvc.post().uri("/api/v1/clients/" + clientId + "/verify")
            .header(CorrelationIdFilter.HEADER, "req-verify-wrong-owner")
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
        assertThat(count("audit_event")).isZero();
    }

    @Test
    void wrongEntityReturns404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), "OTHER-ENTITY", ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        var result = mvc.post().uri("/api/v1/clients/" + clientId + "/verify")
            .header(CorrelationIdFilter.HEADER, "req-verify-wrong-entity")
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
        assertThat(count("audit_event")).isZero();
    }

    @Test
    void softDeletedClientReturns404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.DELETED, VerificationStatus.UNVERIFIED);

        var result = mvc.post().uri("/api/v1/clients/" + clientId + "/verify")
            .header(CorrelationIdFilter.HEADER, "req-verify-deleted")
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
        assertThat(count("audit_event")).isZero();
    }

    @Test
    void unknownClientReturns404NotFound() {
        UUID clientId = UUID.randomUUID();

        var result = mvc.post().uri("/api/v1/clients/" + clientId + "/verify")
            .header(CorrelationIdFilter.HEADER, "req-verify-unknown")
            .with(agentAuth("agent-123", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
        assertThat(count("audit_event")).isZero();
    }

    @Test
    void nonAgentRoleReturns403Forbidden() {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true,
            AGENT_USER_ID,
            UserRole.ADMIN,
            UserAccountStatus.ACTIVE,
            null,
            Instant.parse("2026-09-18T06:00:00Z")
        ));

        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        var result = mvc.post().uri("/api/v1/clients/" + clientId + "/verify")
            .with(agentAuth("admin-user", "client-management/clients.write"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(count("authorization_audit_event")).isEqualTo(1);
    }

    @Test
    void requestWithoutWriteScopeReturns403Forbidden() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);

        var result = mvc.post().uri("/api/v1/clients/" + clientId + "/verify")
            .with(agentAuth("agent-123", "client-management/clients.read"))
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
        } else if (lifecycle == ClientLifecycle.ACTIVE && status == VerificationStatus.APPROVED) {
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
