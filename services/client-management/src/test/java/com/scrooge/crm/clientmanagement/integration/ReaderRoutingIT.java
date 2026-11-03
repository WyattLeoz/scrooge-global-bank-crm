package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.support.TestClients;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import com.scrooge.crm.clientmanagement.domain.shared.ReplicaReads;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransactionRepository;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Transaction lists and client search read the Aurora reader; writes, access checks, audit records and
 * single-client or single-transaction reads use the writer.
 *
 * <p>
 * The "reader" here is a second database with the same schema that the test fills itself, standing in
 * for a replica a few seconds behind: a row written only to the writer is the replica's lag. What a
 * request returns therefore shows which database answered it.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class ReaderRoutingIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static ScratchDatabase replica;

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    @MockitoBean
    private com.scrooge.crm.clientmanagement.infrastructure.usermanagement.UserManagementAuditAdapter auditAccess;

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private ClientRepository clients;
    @Autowired
    private AccountRepository accounts;
    @Autowired
    private BankTransactionRepository transactions;
    @Autowired
    private JdbcTemplate writer;
    @Autowired
    private ReplicaReads replicaReads;

    @DynamicPropertySource
    static void readerDatabase(DynamicPropertyRegistry registry) throws SQLException {
        replica = ScratchDatabase.create("reader");
        Flyway.configure().dataSource(replica.url(), replica.username(), replica.password())
            .defaultSchema("client_management").schemas("client_management")
            .locations("classpath:db/migration/client-management")
            .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
            .load().migrate();
        registry.add("crm.datasource.reader.url", replica::url);
    }

    @BeforeEach
    void activeAgent() {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, AGENT_USER_ID, UserRole.AGENT, UserAccountStatus.ACTIVE, null, Instant.now()));
    }

    @Test
    void transactionListsComeFromTheReaderAndTheirAuditFromTheWriter() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId);
        BankTransaction replicated = persistTransaction(clientId, accountId);
        replicate("client", "client_id", clientId);
        replicate("bank_account", "client_id", clientId);
        replicate("bank_transaction", "client_id", clientId);
        BankTransaction notYetReplicated = persistTransaction(clientId, accountId);
        long auditBefore = count(writer, "transaction_read_audit_outbox");

        var clientList = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions").with(agent()).exchange();
        var accountList = mvc.get().uri("/api/v1/accounts/" + accountId + "/transactions").with(agent()).exchange();
        var detail = mvc.get().uri("/api/v1/transactions/" + notYetReplicated.transactionId()).with(agent()).exchange();

        assertThat(clientList).hasStatus(HttpStatus.OK);
        assertThat(clientList).bodyJson().extractingPath("$.items[*].transactionId").asArray()
            .containsExactly(replicated.transactionId().toString());
        assertThat(accountList).bodyJson().extractingPath("$.items[*].transactionId").asArray()
            .containsExactly(replicated.transactionId().toString());
        assertThat(detail).hasStatus(HttpStatus.OK);
        assertThat(count(writer, "transaction_read_audit_outbox")).isEqualTo(auditBefore + 3);
        assertThat(count(replica.jdbc(), "client_management.transaction_read_audit_outbox")).isZero();
    }

    @Test
    void clientSearchComesFromTheReaderAndOpeningAClientFromTheWriter() {
        UUID replicated = persistClient();
        replicate("client", "client_id", replicated);
        UUID notYetReplicated = persistClient();
        long auditBefore = count(writer, "audit_outbox");

        var search = mvc.get().uri("/api/v1/clients?size=100").with(agent()).exchange();
        var opened = mvc.get().uri("/api/v1/clients/" + notYetReplicated).with(agent()).exchange();

        assertThat(search).hasStatus(HttpStatus.OK);
        assertThat(search).bodyJson().extractingPath("$.items[*].clientId").asArray()
            .contains(replicated.toString()).doesNotContain(notYetReplicated.toString());
        assertThat(opened).hasStatus(HttpStatus.OK);
        assertThat(count(writer, "audit_outbox")).isEqualTo(auditBefore + 1);
        assertThat(count(replica.jdbc(), "client_management.audit_outbox")).isZero();
    }

    @Test
    void theReaderRefusesWrites() {
        assertThat(replicaReads.read(() -> writer.queryForObject("SHOW transaction_read_only", String.class)))
            .isEqualTo("on");
        assertThat(writer.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("off");
        assertThatThrownBy(() -> replicaReads.read(() ->
            writer.update("DELETE FROM client_management.client WHERE client_id = ?", UUID.randomUUID())))
            .hasMessageContaining("read-only");
    }

    private void replicate(String table, String keyColumn, UUID key) {
        List<Map<String, Object>> rows = writer.queryForList(
            "SELECT * FROM client_management." + table + " WHERE " + keyColumn + " = ?", key);
        JdbcTemplate target = new JdbcTemplate(new DriverManagerDataSource(
            replica.url() + "?currentSchema=client_management", replica.username(), replica.password()));
        for (Map<String, Object> row : rows) {
            List<String> columns = new ArrayList<>(row.keySet());
            String sql = "INSERT INTO client_management." + table + " (" + String.join(", ", columns) + ") VALUES ("
                + String.join(", ", columns.stream().map(column -> "?").toList()) + ")";
            target.update(sql, columns.stream().map(row::get).toArray());
        }
    }

    private static long count(JdbcTemplate jdbc, String table) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return count == null ? 0 : count;
    }

    private UUID persistClient() {
        UUID clientId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber(String.format("+65%08d", Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L)),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        Client client = TestClients.create(new ClientId(clientId), LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), profile, Instant.now());
        client.verify(AGENT_USER_ID.toString(), Instant.now());
        clients.saveAndFlush(client);
        return clientId;
    }

    private UUID persistAccount(UUID clientId) {
        return accounts.saveAndFlush(new Account(UUID.randomUUID(), clientId, LEGAL_ENTITY_ID, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01", Instant.now())).accountId();
    }

    private BankTransaction persistTransaction(UUID clientId, UUID accountId) {
        Instant occurredAt = Instant.parse("2026-09-18T09:30:00Z");
        return transactions.saveAndFlush(BankTransaction.create("CORE-BANK", "BTX-" + UUID.randomUUID(),
            clientId, accountId, LEGAL_ENTITY_ID, TransactionType.DEPOSIT, new BigDecimal("1250.5000"), "SGD",
            occurredAt, TransactionStatus.COMPLETED, occurredAt.plusSeconds(30), occurredAt.plusSeconds(60)));
    }

    private static RequestPostProcessor agent() {
        var identity = new AccessTokenIdentity("agent-123", "refresh-family-123", Instant.now().minusSeconds(60),
            "test-frontend-client", Set.of("client-management/clients.read"));
        return authentication(new UsernamePasswordAuthenticationToken(identity, null,
            Set.of(new SimpleGrantedAuthority("SCOPE_client-management/clients.read"))));
    }
}
