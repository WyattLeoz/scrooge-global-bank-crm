package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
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
import java.math.BigDecimal;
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

/**
 * Docker-backed proof that the Account routes enforce real ownership and legal-entity rules through
 * the local authorization path (not a mocked service): only the owning agent of a client in this
 * legal entity can use account routes, and other agents, other entities, and soft-deleted clients
 * fail closed with an indistinguishable response across reads and mutations.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AccountApiAuthorizationIT {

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
    private final AccountRepository accounts;
    private final JdbcTemplate jdbc;

    @Autowired
    AccountApiAuthorizationIT(MockMvcTester mvc, ClientRepository clients, AccountRepository accounts, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.clients = clients;
        this.accounts = accounts;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void activeAgent() {
        // Each test uses a fresh client identifier, so no destructive cleanup is required (and
        // bank_account is deliberately hard-delete-protected).
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, AGENT_USER_ID, UserRole.AGENT, UserAccountStatus.ACTIVE, null, Instant.now()));
    }

    @Test
    void owningAgentCanListAndReadTheirClientsAccount() {
        UUID clientId = persistClient(AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE);
        Account account = persistAccount(clientId, LEGAL_ENTITY_ID);

        var list = mvc.get().uri("/api/v1/clients/" + clientId + "/accounts").with(readAgentAuth()).exchange();
        var get = mvc.get().uri("/api/v1/accounts/" + account.accountId()).with(readAgentAuth()).exchange();

        assertThat(list).hasStatus(HttpStatus.OK);
        assertThat(list).bodyJson().extractingPath("$.items[0].accountId").asString().isEqualTo(account.accountId().toString());
        assertThat(get).hasStatus(HttpStatus.OK);
        assertThat(get).bodyJson().extractingPath("$.accountId").asString().isEqualTo(account.accountId().toString());
    }

    @Test
    void anotherAgentCannotUseAnyAccountRoute() {
        UUID clientId = persistClient(OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE);
        Account account = persistAccount(clientId, LEGAL_ENTITY_ID);
        long auditsBefore = deniedAuditCount();

        var list = mvc.get().uri("/api/v1/clients/" + clientId + "/accounts")
            .header("X-Correlation-ID", "other-agent-list").with(readAgentAuth()).exchange();
        var get = mvc.get().uri("/api/v1/accounts/" + account.accountId())
            .header("X-Correlation-ID", "other-agent-get").with(readAgentAuth()).exchange();
        var create = mvc.post().uri("/api/v1/accounts")
            .header("X-Correlation-ID", "other-agent-create")
            .header("Idempotency-Key", "other-agent-create-" + UUID.randomUUID())
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .content(createBody(clientId)).with(readAgentAuth()).exchange();
        var delete = mvc.delete().uri("/api/v1/accounts/" + account.accountId())
            .header("X-Correlation-ID", "other-agent-delete")
            .header("Idempotency-Key", "other-agent-delete-" + UUID.randomUUID())
            .with(readAgentAuth()).exchange();

        assertThat(list).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(create).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(delete).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(list).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(get).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(create).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(delete).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(deniedAuditCount()).isEqualTo(auditsBefore + 4);
        assertDeniedAudit("other-agent-list", "CLIENT_UNAVAILABLE");
        assertDeniedAudit("other-agent-get", "CLIENT_UNAVAILABLE");
        assertDeniedAudit("other-agent-create", "OWNERSHIP_MISMATCH");
        assertDeniedAudit("other-agent-delete", "CLIENT_UNAVAILABLE");
    }

    @Test
    void crossEntityClientIsIndistinguishableFromAbsenceOnEveryAccountRoute() {
        // The account/client rows belong to another legal entity, but this deployment's actor is
        // bound to SG-TEST-ENTITY, so the owning agent still cannot reach them here.
        UUID clientId = persistClient(AGENT_USER_ID.toString(), "OTHER-ENTITY", ClientLifecycle.ACTIVE);
        Account account = persistAccount(clientId, "OTHER-ENTITY");
        long auditsBefore = deniedAuditCount();

        var list = mvc.get().uri("/api/v1/clients/" + clientId + "/accounts")
            .header("X-Correlation-ID", "cross-entity-list").with(readAgentAuth()).exchange();
        var get = mvc.get().uri("/api/v1/accounts/" + account.accountId())
            .header("X-Correlation-ID", "cross-entity-get").with(readAgentAuth()).exchange();
        var create = mvc.post().uri("/api/v1/accounts")
            .header("X-Correlation-ID", "cross-entity-create")
            .header("Idempotency-Key", "cross-entity-create-" + UUID.randomUUID())
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .content(createBody(clientId)).with(readAgentAuth()).exchange();
        var delete = mvc.delete().uri("/api/v1/accounts/" + account.accountId())
            .header("X-Correlation-ID", "cross-entity-delete")
            .header("Idempotency-Key", "cross-entity-delete-" + UUID.randomUUID())
            .with(readAgentAuth()).exchange();

        assertThat(list).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(create).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(delete).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(list).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(get).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(create).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(delete).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(deniedAuditCount()).isEqualTo(auditsBefore + 4);
        assertDeniedAudit("cross-entity-list", "CLIENT_UNAVAILABLE");
        assertDeniedAudit("cross-entity-get", "CLIENT_UNAVAILABLE");
        assertDeniedAudit("cross-entity-create", "ENTITY_MISMATCH");
        assertDeniedAudit("cross-entity-delete", "CLIENT_UNAVAILABLE");
    }

    @Test
    void softDeletedClientsAccountsAreNotReachable() {
        UUID clientId = persistClient(AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.DELETED);

        var list = mvc.get().uri("/api/v1/clients/" + clientId + "/accounts").with(readAgentAuth()).exchange();

        assertThat(list).hasStatus(HttpStatus.NOT_FOUND);
    }

    private UUID persistClient(String owningAgentId, String legalEntityId, ClientLifecycle lifecycle) {
        UUID clientId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber(uniquePhone()),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        Client client = Client.create(new ClientId(clientId), legalEntityId, owningAgentId, profile, Instant.now());
        if (lifecycle == ClientLifecycle.DELETED) {
            client.softDelete(Instant.now());
        }
        clients.saveAndFlush(client);
        return clientId;
    }

    private Account persistAccount(UUID clientId, String legalEntityId) {
        return accounts.saveAndFlush(new Account(UUID.randomUUID(), clientId, legalEntityId, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01", Instant.now()));
    }

    private long deniedAuditCount() {
        Long count = jdbc.queryForObject(
            "SELECT count(*) FROM authorization_audit_event WHERE outcome = 'DENIED'",
            Long.class
        );
        return count == null ? 0 : count;
    }

    private void assertDeniedAudit(String correlationId, String reason) {
        Integer count = jdbc.queryForObject(
            """
                SELECT count(*) FROM authorization_audit_event
                WHERE correlation_id = ? AND actor_reference = ? AND outcome = 'DENIED' AND reason = ?
                """,
            Integer.class,
            correlationId,
            AGENT_USER_ID.toString(),
            reason
        );
        assertThat(count).isEqualTo(1);
    }

    private static String uniquePhone() {
        long suffix = Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L;
        return String.format("+65%08d", suffix);
    }

    private static String createBody(UUID clientId) {
        return """
            {"clientId":"%s","accountType":"Savings","accountStatus":"Active",
             "openingDate":"2026-09-12","initialDeposit":10.0000,
             "currency":"SGD","branchId":"SG-01"}
            """.formatted(clientId);
    }

    private static RequestPostProcessor readAgentAuth() {
        return authentication(new UsernamePasswordAuthenticationToken(
            new AccessTokenIdentity("agent-123", "refresh-family-123", Instant.now().minusSeconds(60),
                "test-frontend-client", Set.of("accounts.read")),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_accounts.read"),
                new SimpleGrantedAuthority("SCOPE_accounts.write"))));
    }
}
