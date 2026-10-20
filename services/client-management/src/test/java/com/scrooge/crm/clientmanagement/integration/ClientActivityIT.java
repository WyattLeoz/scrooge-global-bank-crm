package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.infrastructure.usermanagement.UserManagementAuditAdapter;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary;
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
import java.util.List;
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
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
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
class ClientActivityIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID OTHER_AGENT_USER_ID = UUID.fromString("9e7759cc-9b26-5c55-ab93-db6e9e45cfc2");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    @MockitoBean
    private UserManagementAuditAdapter auditAccess;

    private final MockMvcTester mvc;
    private final ClientRepository clients;
    private final JdbcTemplate jdbc;

    @Autowired
    ClientActivityIT(MockMvcTester mvc, ClientRepository clients, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.clients = clients;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void setupMocksAndDatabase() {
        jdbc.update("DELETE FROM audit_outbox");
        jdbc.update("DELETE FROM email_outbox");
        jdbc.update("DELETE FROM authorization_audit_outbox");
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
    void owningAgent_retrievesClientActivity_success200_safeRedactionAndAbsenceOfSystemLogs() throws Exception {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        UUID eventId1 = UUID.randomUUID();
        UUID eventId2 = UUID.randomUUID();
        Instant time1 = Instant.parse("2026-09-18T10:00:00Z");
        Instant time2 = Instant.parse("2026-09-18T11:00:00Z");

        ClientActivitySummary summary1 = new ClientActivitySummary(
            eventId1,
            clientId,
            AGENT_USER_ID.toString(),
            AuditAction.UPDATE,
            AuditOutcome.SUCCESS,
            time2,
            "corr-update"
        );
        ClientActivitySummary summary2 = new ClientActivitySummary(
            eventId2,
            clientId,
            AGENT_USER_ID.toString(),
            AuditAction.CREATE,
            AuditOutcome.SUCCESS,
            time1,
            "corr-create"
        );

        when(auditAccess.findClientActivity(eq(LEGAL_ENTITY_ID), eq(clientId), eq(PageRequest.of(0, 20))))
            .thenReturn(new PageImpl<>(List.of(summary1, summary2), PageRequest.of(0, 20), 2));

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity?page=0&size=20", clientId)
            .header("X-Correlation-ID", "req-activity-owner")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items[0].eventId").asString().isEqualTo(eventId1.toString());
        assertThat(result).bodyJson().extractingPath("$.items[0].action").asString().isEqualTo("UPDATE");
        assertThat(result).bodyJson().extractingPath("$.items[0].description").asString().isEqualTo("Updated client profile");
        assertThat(result).bodyJson().extractingPath("$.items[1].eventId").asString().isEqualTo(eventId2.toString());
        assertThat(result).bodyJson().extractingPath("$.items[1].action").asString().isEqualTo("CREATE");
        assertThat(result).bodyJson().extractingPath("$.items[1].description").asString().isEqualTo("Created client profile");
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").asNumber().isEqualTo(2);

        // Safe redaction: raw encrypted payload, ciphertext, or key IDs must not be present
        String responseBody = result.getResponse().getContentAsString();
        assertThat(responseBody)
            .doesNotContain("changeData")
            .doesNotContain("encryptedChangeData")
            .doesNotContain("encrypted_change_data")
            .doesNotContain("encryptionKeyId")
            .doesNotContain("AUTHORIZATION_AUDIT");
    }

    @Test
    void unownedClient_returns404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity", clientId)
            .header("X-Correlation-ID", "req-activity-unowned")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/client-not-found");
    }

    @Test
    void crossEntityClient_returns404NotFound() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), "OTHER-LEGAL-ENTITY", ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity", clientId)
            .header("X-Correlation-ID", "req-activity-cross-entity")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/client-not-found");
    }

    @Test
    void deletedClient_returns404NotFound_enforcingDeletedClientPolicy() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.DELETED, VerificationStatus.APPROVED);

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity", clientId)
            .header("X-Correlation-ID", "req-activity-deleted")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/client-not-found");
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"ADMIN", "ROOT_ADMIN"})
    void administrator_readsActivityAcrossOwners(UserRole role) {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true,
            UUID.randomUUID(),
            role,
            UserAccountStatus.ACTIVE,
            null,
            Instant.parse("2026-09-18T06:00:00Z")
        ));

        UUID eventId = UUID.randomUUID();
        var activity = new ClientActivitySummary(eventId, clientId, AGENT_USER_ID.toString(),
            AuditAction.UPDATE, AuditOutcome.SUCCESS, Instant.parse("2026-09-18T10:00:00Z"), "corr-update");
        when(auditAccess.findClientActivity(eq(LEGAL_ENTITY_ID), eq(clientId), eq(PageRequest.of(0, 20))))
            .thenReturn(new PageImpl<>(List.of(activity), PageRequest.of(0, 20), 1));

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity", clientId)
            .header("X-Correlation-ID", "req-activity-admin")
            .with(agentAuth("admin-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items[0].eventId").asString().isEqualTo(eventId.toString());
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").asNumber().isEqualTo(1);
    }

    @Test
    void auditStoreFailure_returns503ServiceUnavailable() {
        UUID clientId = UUID.randomUUID();
        persistClient(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED);

        when(auditAccess.findClientActivity(any(), any(), any()))
            .thenThrow(new AuditStoreException("Shared audit owner is currently unavailable"));

        var result = mvc.get().uri("/api/v1/clients/{clientId}/activity", clientId)
            .header("X-Correlation-ID", "req-activity-failure")
            .with(agentAuth("agent-123", "client-management/clients.read"))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/dependency-unavailable");
    }

    private void persistClient(
        UUID clientId,
        String owningAgentId,
        String legalEntityId,
        ClientLifecycle lifecycle,
        VerificationStatus verificationStatus
    ) {
        Instant now = Instant.parse("2026-09-18T08:00:00Z");
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"),
            new PersonName("Tan"),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress("jane." + clientId + "@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        Client client = Client.create(new ClientId(clientId), legalEntityId, owningAgentId, profile, now);
        if (verificationStatus == VerificationStatus.APPROVED) {
            client.verify(owningAgentId, now);
        }
        if (lifecycle == ClientLifecycle.DELETED) {
            client.softDelete(now);
        }
        clients.saveAndFlush(client);
    }

    private RequestPostProcessor agentAuth(String subject, String scope) {
        AccessTokenIdentity identity = new AccessTokenIdentity(
            subject,
            "origin-jti-123",
            Instant.parse("2026-09-18T05:55:00Z"),
            "test-frontend-client",
            Set.of(scope)
        );
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
            identity,
            null,
            List.of(new SimpleGrantedAuthority("SCOPE_" + scope))
        );
        return authentication(authentication);
    }
}
