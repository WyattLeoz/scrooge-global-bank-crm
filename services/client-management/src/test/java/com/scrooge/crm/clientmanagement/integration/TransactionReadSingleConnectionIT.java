package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransactionRepository;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import com.scrooge.crm.clientmanagement.support.TestClients;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Every transaction read route, granted or denied, completes on a one-connection pool.
 *
 * <p>The read audit commits in a transaction of its own. When the route also held a writer transaction
 * open around it, each request needed two writer connections at once, and a burst that took every
 * connection for the outer transaction left none for the audit: requests waited out the pool timeout
 * and failed (deployed load test, 7 November 2026: {@code active=20, idle=0, waiting=57}). With one
 * connection, any route that still holds two at once fails here.
 */
@SpringBootTest(properties = {
    "spring.datasource.hikari.maximum-pool-size=1",
    "spring.datasource.hikari.minimum-idle=1",
    "spring.datasource.hikari.connection-timeout=1000"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class TransactionReadSingleConnectionIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("5b1e2a6c-3f47-4d8e-9a10-7c2b8e4f6d31");
    private static final UUID OTHER_AGENT_USER_ID = UUID.fromString("6c2f3b7d-4058-4e9f-ab21-8d3c9f5a7e42");

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    @MockitoBean
    private com.scrooge.crm.clientmanagement.infrastructure.usermanagement.UserManagementAuditAdapter auditAccess;

    private final MockMvcTester mvc;
    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final BankTransactionRepository transactions;
    private final JdbcTemplate jdbc;

    @Autowired
    TransactionReadSingleConnectionIT(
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
    void grantedReadsCompleteAndAreAuditedOnOneConnection() {
        UUID clientId = persistClient(AGENT_USER_ID.toString());
        UUID accountId = persistAccount(clientId);
        BankTransaction transaction = persistTransaction(clientId, accountId);
        long before = auditCount("SUCCEEDED");

        var clientList = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions").with(agent()).exchange();
        var accountList = mvc.get().uri("/api/v1/accounts/" + accountId + "/transactions").with(agent()).exchange();
        var detail = mvc.get().uri("/api/v1/transactions/" + transaction.transactionId()).with(agent()).exchange();

        assertThat(clientList).hasStatus(HttpStatus.OK);
        assertThat(accountList).hasStatus(HttpStatus.OK);
        assertThat(accountList).bodyJson().extractingPath("$.items[0].transactionId").asString()
            .isEqualTo(transaction.transactionId().toString());
        assertThat(detail).hasStatus(HttpStatus.OK);
        assertThat(auditCount("SUCCEEDED")).isEqualTo(before + 3);
    }

    @Test
    void deniedAndUnresolvedReadsCompleteAndAreAuditedOnOneConnection() {
        UUID clientId = persistClient(OTHER_AGENT_USER_ID.toString());
        UUID accountId = persistAccount(clientId);
        BankTransaction transaction = persistTransaction(clientId, accountId);
        long before = auditCount("DENIED");

        var clientList = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions").with(agent()).exchange();
        var accountList = mvc.get().uri("/api/v1/accounts/" + accountId + "/transactions").with(agent()).exchange();
        var detail = mvc.get().uri("/api/v1/transactions/" + transaction.transactionId()).with(agent()).exchange();
        var missingAccount = mvc.get().uri("/api/v1/accounts/" + UUID.randomUUID() + "/transactions")
            .with(agent()).exchange();

        assertThat(clientList).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(accountList).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(detail).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(missingAccount).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(auditCount("DENIED")).isEqualTo(before + 4);
    }

    private long auditCount(String outcome) {
        Long count = jdbc.queryForObject(
            "SELECT count(*) FROM transaction_read_audit_outbox WHERE outcome = ?", Long.class, outcome);
        return count == null ? 0 : count;
    }

    private UUID persistClient(String owningAgentId) {
        UUID clientId = UUID.randomUUID();
        long suffix = Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L;
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber(String.format("+65%08d", suffix)),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        Client client = TestClients.create(new ClientId(clientId), LEGAL_ENTITY_ID, owningAgentId, profile, Instant.now());
        client.verify(owningAgentId, Instant.now());
        clients.saveAndFlush(client);
        return clientId;
    }

    private UUID persistAccount(UUID clientId) {
        return accounts.saveAndFlush(new Account(UUID.randomUUID(), clientId, LEGAL_ENTITY_ID, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01", Instant.now())).accountId();
    }

    private BankTransaction persistTransaction(UUID clientId, UUID accountId) {
        Instant occurredAt = Instant.parse("2026-09-18T09:30:00Z");
        return transactions.saveAndFlush(BankTransaction.create("CORE_BANKING_SIMULATOR", "BTX-" + UUID.randomUUID(),
            clientId, accountId, LEGAL_ENTITY_ID, TransactionType.DEPOSIT, new BigDecimal("1250.5000"), "SGD",
            occurredAt, TransactionStatus.COMPLETED, occurredAt.plusSeconds(30), occurredAt.plusSeconds(60)));
    }

    private static RequestPostProcessor agent() {
        return authentication(new UsernamePasswordAuthenticationToken(
            new AccessTokenIdentity("agent-single-connection", "refresh-family-single-connection",
                Instant.now().minusSeconds(60), "test-frontend-client", Set.of("client-management/clients.read")),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_client-management/clients.read"))));
    }
}
