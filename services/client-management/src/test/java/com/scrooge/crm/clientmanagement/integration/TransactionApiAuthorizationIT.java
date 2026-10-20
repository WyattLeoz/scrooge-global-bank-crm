package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransactionRepository;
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
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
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

/**
 * Docker-backed proof that the transaction read routes enforce real ownership and legal-entity rules
 * through the local authorization path, and that successful and denied reads durably commit
 * sanitized local audit intent. Assigned Agents and read-only administrators may read within this legal entity.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class TransactionApiAuthorizationIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID OTHER_AGENT_USER_ID = UUID.fromString("9e7759cc-9b26-5c55-ab93-db6e9e45cfc2");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    // The shared audit store is owned by User Management, outside this database fixture.
    @MockitoBean
    private com.scrooge.crm.clientmanagement.infrastructure.usermanagement.UserManagementAuditAdapter auditAccess;

    private final MockMvcTester mvc;
    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final BankTransactionRepository transactions;
    private final JdbcTemplate jdbc;

    @Autowired
    TransactionApiAuthorizationIT(
        MockMvcTester mvc,
        ClientRepository clients,
        AccountRepository accounts,
        BankTransactionRepository transactions,
        JdbcTemplate jdbc
    ) {
        this.mvc = mvc;
        this.clients = clients;
        this.accounts = accounts;
        this.transactions = transactions;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void activeAgent() {
        when(auditAccess.findClientActivity(any(), any(), any())).thenReturn(org.springframework.data.domain.Page.empty());
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, AGENT_USER_ID, UserRole.AGENT, UserAccountStatus.ACTIVE, null, Instant.now()));
    }

    @Test
    void owningAgentCanListClientAndAccountHistoryAndReadDetail() {
        UUID clientId = persistClient(AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE);
        UUID accountId = persistAccount(clientId, LEGAL_ENTITY_ID);
        BankTransaction transaction = persistTransaction(clientId, accountId);
        long auditBefore = transactionReadAuditCount();

        var clientList = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions")
            .with(readAgentAuth()).exchange();
        var accountList = mvc.get().uri("/api/v1/accounts/" + accountId + "/transactions")
            .with(readAgentAuth()).exchange();
        var detail = mvc.get().uri("/api/v1/transactions/" + transaction.transactionId())
            .with(readAgentAuth()).exchange();

        assertThat(clientList).hasStatus(HttpStatus.OK);
        assertThat(clientList).bodyJson().extractingPath("$.items[0].transactionId").asString()
            .isEqualTo(transaction.transactionId().toString());
        assertThat(accountList).hasStatus(HttpStatus.OK);
        assertThat(detail).hasStatus(HttpStatus.OK);
        assertThat(detail).bodyJson().extractingPath("$.currency").asString().isEqualTo("SGD");
        assertThat(transactionReadAuditCount()).isEqualTo(auditBefore + 3);
        assertThat(successfulReadAuditCount()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void anotherAgentCannotReadAnyTransactionRouteAndDenialsAreAudited() {
        UUID clientId = persistClient(OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE);
        UUID accountId = persistAccount(clientId, LEGAL_ENTITY_ID);
        BankTransaction transaction = persistTransaction(clientId, accountId);
        long auditBefore = transactionReadAuditCount();

        var clientList = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions")
            .header("X-Correlation-ID", "tx-other-agent-list").with(readAgentAuth()).exchange();
        var accountList = mvc.get().uri("/api/v1/accounts/" + accountId + "/transactions")
            .header("X-Correlation-ID", "tx-other-agent-account").with(readAgentAuth()).exchange();
        var detail = mvc.get().uri("/api/v1/transactions/" + transaction.transactionId())
            .header("X-Correlation-ID", "tx-other-agent-detail").with(readAgentAuth()).exchange();

        assertThat(clientList).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(accountList).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(detail).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(clientList).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(detail).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(transactionReadAuditCount()).isEqualTo(auditBefore + 3);
        assertDeniedReadAudit("tx-other-agent-list", "TRANSACTIONS_LISTED");
        assertDeniedReadAudit("tx-other-agent-account", "TRANSACTIONS_LISTED");
        assertDeniedReadAudit("tx-other-agent-detail", "TRANSACTION_READ");
    }

    @Test
    void crossEntityClientIsIndistinguishableFromAbsence() {
        UUID clientId = persistClient(AGENT_USER_ID.toString(), "OTHER-ENTITY", ClientLifecycle.ACTIVE);
        UUID accountId = persistAccount(clientId, "OTHER-ENTITY");
        BankTransaction transaction = persistTransaction(clientId, accountId, "OTHER-ENTITY");

        var clientList = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions")
            .header("X-Correlation-ID", "tx-cross-entity-list").with(readAgentAuth()).exchange();
        var detail = mvc.get().uri("/api/v1/transactions/" + transaction.transactionId())
            .header("X-Correlation-ID", "tx-cross-entity-detail").with(readAgentAuth()).exchange();

        assertThat(clientList).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(detail).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(detail).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        // A cross-entity transaction is unresolved in this deployment, so the detail denial is
        // recorded as a resource-scoped TRANSACTION_READ rather than a client-scoped denial.
        Integer resourceDenials = jdbc.queryForObject(
            """
                SELECT count(*) FROM transaction_read_audit_outbox
                WHERE correlation_id = ? AND action = 'TRANSACTION_READ' AND outcome = 'DENIED'
                  AND reason_category = 'RESOURCE_UNAVAILABLE' AND transaction_id = ?
                """,
            Integer.class, "tx-cross-entity-detail", transaction.transactionId());
        assertThat(resourceDenials).isEqualTo(1);
    }

    @Test
    void authorizationDependencyFailureIsAuditedAsAFailedTransactionRead() {
        // The User Management decision dependency is unavailable: the read fails closed with 503, but
        // the attempt is durably captured as a FAILED transaction read, not only generic evidence.
        org.mockito.Mockito.when(authorizationPort.check(any()))
            .thenThrow(new com.scrooge.crm.clientmanagement.domain.security.AuthorizationDependencyException(
                com.scrooge.crm.clientmanagement.domain.security.AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE,
                new IllegalStateException("user management down")));
        UUID transactionId = UUID.randomUUID();

        var result = mvc.get().uri("/api/v1/transactions/" + transactionId)
            .header("X-Correlation-ID", "tx-dep-failure").with(readAgentAuth()).exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("dependency-unavailable");
        Integer failedReads = jdbc.queryForObject(
            """
                SELECT count(*) FROM transaction_read_audit_outbox
                WHERE correlation_id = ? AND action = 'TRANSACTION_READ' AND outcome = 'FAILED'
                  AND reason_category = 'AUTHORIZATION_UNAVAILABLE' AND transaction_id = ?
                """,
            Integer.class, "tx-dep-failure", transactionId);
        assertThat(failedReads).isEqualTo(1);
    }

    @Test
    void softDeletedAccountHistoryRemainsReadableForTheOwningAgent() {
        UUID clientId = persistClient(AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE);
        UUID accountId = persistAccount(clientId, LEGAL_ENTITY_ID);
        BankTransaction transaction = persistTransaction(clientId, accountId);
        jdbc.update("UPDATE bank_account SET deleted_at = created_at + INTERVAL '1 second' WHERE account_id = ?", accountId);

        var accountList = mvc.get().uri("/api/v1/accounts/" + accountId + "/transactions")
            .with(readAgentAuth()).exchange();

        assertThat(accountList).hasStatus(HttpStatus.OK);
        assertThat(accountList).bodyJson().extractingPath("$.items[0].transactionId").asString()
            .isEqualTo(transaction.transactionId().toString());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = UserRole.class, names = {"ADMIN", "ROOT_ADMIN"})
    void administratorReadsAcrossAgentsButCannotWriteOrCrossEntityOrReadDeletedClients(UserRole role) {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, AGENT_USER_ID, role, UserAccountStatus.ACTIVE, null, Instant.now()));
        UUID clientId = persistClient(OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE);
        UUID accountId = persistAccount(clientId, LEGAL_ENTITY_ID);
        BankTransaction transaction = persistTransaction(clientId, accountId);
        long auditBefore = transactionReadAuditCount();
        for (String path : new String[] {
            "/api/v1/clients", "/api/v1/clients/" + clientId,
            "/api/v1/clients/" + clientId + "/activity",
            "/api/v1/clients/" + clientId + "/verification-reviews",
            "/api/v1/clients/" + clientId + "/accounts", "/api/v1/accounts/" + accountId,
            "/api/v1/clients/" + clientId + "/transactions",
            "/api/v1/accounts/" + accountId + "/transactions",
            "/api/v1/transactions/" + transaction.transactionId()
        }) {
            assertThat(mvc.get().uri(path).with(staffAuth()).exchange()).hasStatus(HttpStatus.OK);
        }
        assertThat(transactionReadAuditCount()).isEqualTo(auditBefore + 3);
        assertThat(mvc.get().uri("/api/v1/clients?search=" + clientId).with(staffAuth()).exchange())
            .hasStatus(HttpStatus.OK);
        for (String path : new String[] {"/api/v1/clients", "/api/v1/accounts",
            "/api/v1/clients/" + clientId + "/verify", "/api/v1/clients/" + clientId + "/verification-reviews"}) {
            assertThat(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON).content("{}")
                .header("X-CRM-User-Initiated", "false").with(staffAuth()).exchange()).hasStatus(HttpStatus.FORBIDDEN);
        }
        assertThat(mvc.put().uri("/api/v1/clients/" + clientId).contentType(MediaType.APPLICATION_JSON).content("{}")
            .with(staffAuth()).exchange()).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.delete().uri("/api/v1/clients/" + clientId).with(staffAuth()).exchange()).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.delete().uri("/api/v1/accounts/" + accountId).with(staffAuth()).exchange()).hasStatus(HttpStatus.FORBIDDEN);
        // The existing composite foreign key independently prevents inconsistent account/client entities.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> persistAccount(clientId, "OTHER-ENTITY"))
            .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        UUID foreign = persistClient(OTHER_AGENT_USER_ID.toString(), "OTHER-ENTITY", ClientLifecycle.ACTIVE);
        UUID foreignAccount = persistAccount(foreign, "OTHER-ENTITY");
        BankTransaction foreignTx = persistTransaction(foreign, foreignAccount, "OTHER-ENTITY");
        UUID deleted = persistClient(OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.DELETED);
        for (String path : new String[] {"/api/v1/clients/" + foreign, "/api/v1/clients/" + deleted,
            "/api/v1/clients/" + foreign + "/accounts", "/api/v1/accounts/" + foreignAccount,
            "/api/v1/clients/" + foreign + "/transactions", "/api/v1/clients/" + deleted + "/transactions",
            "/api/v1/accounts/" + foreignAccount + "/transactions", "/api/v1/transactions/" + foreignTx.transactionId()}) {
            assertThat(mvc.get().uri(path).with(staffAuth()).exchange()).hasStatus(HttpStatus.NOT_FOUND);
        }
        assertThat(mvc.get().uri("/api/v1/clients?size=100").with(staffAuth()).exchange())
            .bodyJson().extractingPath("$.items[*].clientId").asArray()
            .contains(clientId.toString()).doesNotContain(foreign.toString(), deleted.toString());
        UUID inactive = persistClient(OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.INACTIVE);
        assertThat(mvc.get().uri("/api/v1/clients/" + inactive).with(staffAuth()).exchange()).hasStatus(HttpStatus.OK);
    }

    private static RequestPostProcessor staffAuth() {
        var identity = new AccessTokenIdentity("admin-sub", "admin-session", Instant.now().minusSeconds(60),
            "frontend-client", Set.of("client-management/clients.read", "client-management/clients.write",
                "accounts.read", "accounts.write"));
        return authentication(UsernamePasswordAuthenticationToken.authenticated(identity, "n/a",
            identity.scopes().stream().map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope)).toList()));
    }

    @Test
    void noPositiveDecisionSurvivesARoleChangeOnTheNextRequest() {
        UUID clientId = persistClient(OTHER_AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE);
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, AGENT_USER_ID, UserRole.ADMIN, UserAccountStatus.ACTIVE, null, Instant.now()));
        var granted = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions")
            .with(readAgentAuth()).exchange();

        // A role change must replace the previous entity-wide administrator read scope.
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, AGENT_USER_ID, UserRole.AGENT, UserAccountStatus.ACTIVE, null, Instant.now()));
        var denied = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions")
            .with(readAgentAuth()).exchange();

        assertThat(granted).hasStatus(HttpStatus.OK);
        assertThat(denied).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void noPositiveDecisionSurvivesAnAccountStatusChangeOnTheNextRequest() {
        UUID clientId = persistClient(AGENT_USER_ID.toString(), LEGAL_ENTITY_ID, ClientLifecycle.ACTIVE);
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, AGENT_USER_ID, UserRole.AGENT, UserAccountStatus.ACTIVE, null, Instant.now()));
        var granted = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions")
            .with(readAgentAuth()).exchange();

        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, AGENT_USER_ID, UserRole.AGENT, UserAccountStatus.DISABLED, null, Instant.now()));
        var denied = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions")
            .with(readAgentAuth()).exchange();

        assertThat(granted).hasStatus(HttpStatus.OK);
        assertThat(denied).hasStatus(HttpStatus.FORBIDDEN);
    }

    private UUID persistClient(String owningAgentId, String legalEntityId, ClientLifecycle lifecycle) {
        UUID clientId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber(uniquePhone()),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        Client client = Client.create(new ClientId(clientId), legalEntityId, owningAgentId, profile, Instant.now());
        if (lifecycle == ClientLifecycle.ACTIVE) client.verify(owningAgentId, Instant.now());
        if (lifecycle == ClientLifecycle.DELETED) {
            client.softDelete(Instant.now());
        }
        clients.saveAndFlush(client);
        return clientId;
    }

    private UUID persistAccount(UUID clientId, String legalEntityId) {
        Account account = new Account(UUID.randomUUID(), clientId, legalEntityId, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01", Instant.now());
        return accounts.saveAndFlush(account).accountId();
    }

    private BankTransaction persistTransaction(UUID clientId, UUID accountId) {
        return persistTransaction(clientId, accountId, LEGAL_ENTITY_ID);
    }

    private BankTransaction persistTransaction(UUID clientId, UUID accountId, String legalEntityId) {
        Instant occurredAt = Instant.parse("2026-09-18T09:30:00Z");
        return transactions.saveAndFlush(BankTransaction.create("CORE_BANKING_SIMULATOR", "BTX-" + UUID.randomUUID(),
            clientId, accountId, legalEntityId, TransactionType.DEPOSIT, new BigDecimal("1250.5000"), "SGD",
            occurredAt, TransactionStatus.COMPLETED, occurredAt.plusSeconds(30), occurredAt.plusSeconds(60)));
    }

    @Test
    void readAuditTableStoresNoAmountDescriptionOrRawPayload() {
        // The audit row holds only sanitized fields; amount, description, and raw source payload
        // columns do not exist on the transaction read audit outbox.
        var columns = jdbc.queryForList("""
            SELECT column_name FROM information_schema.columns
            WHERE table_name = 'transaction_read_audit_outbox'
            """, String.class);
        assertThat(columns)
            .contains("actor_id", "action", "outcome", "reason_category", "client_id", "account_id",
                "transaction_id", "legal_entity_id", "correlation_id", "occurred_at")
            .doesNotContain("amount", "description", "payload", "raw_payload", "source_payload");
    }

    private long transactionReadAuditCount() {
        Long count = jdbc.queryForObject("SELECT count(*) FROM transaction_read_audit_outbox", Long.class);
        return count == null ? 0 : count;
    }

    private long successfulReadAuditCount() {
        Long count = jdbc.queryForObject(
            "SELECT count(*) FROM transaction_read_audit_outbox WHERE outcome = 'SUCCEEDED'", Long.class);
        return count == null ? 0 : count;
    }

    private void assertDeniedReadAudit(String correlationId, String action) {
        Integer count = jdbc.queryForObject(
            """
                SELECT count(*) FROM transaction_read_audit_outbox
                WHERE correlation_id = ? AND actor_id = ? AND outcome = 'DENIED' AND action = ?
                """,
            Integer.class,
            correlationId,
            AGENT_USER_ID.toString(),
            action
        );
        assertThat(count).isEqualTo(1);
    }

    private static String uniquePhone() {
        long suffix = Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L;
        return String.format("+65%08d", suffix);
    }

    private static RequestPostProcessor readAgentAuth() {
        return authentication(new UsernamePasswordAuthenticationToken(
            new AccessTokenIdentity("agent-123", "refresh-family-123", Instant.now().minusSeconds(60),
                "test-frontend-client", Set.of("client-management/clients.read")),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_client-management/clients.read"))));
    }
}
