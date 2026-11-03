package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.support.TestClients;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.TransactionImportRunner;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Transaction history pages cached in Valkey: a repeated page is served from the cache, but only after
 * the same access check as an uncached one, and never to another Agent; an import clears the cache; and
 * with Valkey gone the page still loads from Aurora. A hit is proven by changing the row in PostgreSQL
 * after the first read: only the cache can still return the old amount.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TransactionPageCacheIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final UUID OTHER_AGENT = UUID.fromString("9e7759cc-9b26-5c55-ab93-db6e9e45cfc2");
    private static final GenericContainer<?> VALKEY = new GenericContainer<>("valkey/valkey:8.0-alpine")
        .withExposedPorts(6379);
    private static final Path BANK_FILES = emptyInbox();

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
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionImportRunner importer;

    @DynamicPropertySource
    static void valkey(DynamicPropertyRegistry registry) {
        VALKEY.start();
        registry.add("crm.cache.valkey.host", VALKEY::getHost);
        registry.add("crm.cache.valkey.port", () -> VALKEY.getMappedPort(6379));
        registry.add("crm.cache.valkey.retry-after", () -> "1ms");
        registry.add("crm.bank-files.directory", BANK_FILES::toString);
    }

    @AfterAll
    static void stopValkey() {
        VALKEY.stop();
    }

    @BeforeEach
    void signedIn() {
        actingAs(AGENT);
    }

    @Test
    @Order(1)
    void theSecondReadIsACacheHitAndTheAccessCheckStillRuns() {
        UUID clientId = persistClient(AGENT);
        UUID accountId = persistAccount(clientId);
        BankTransaction transaction = persistTransaction(clientId, accountId);
        String path = "/api/v1/clients/" + clientId + "/transactions";
        long auditBefore = readAudits();

        assertThat(mvc.get().uri(path).with(agent()).exchange()).bodyJson()
            .extractingPath("$.items[0].transactionId").asString().isEqualTo(transaction.transactionId().toString());
        jdbc.update("UPDATE bank_transaction SET amount = 1 WHERE transaction_id = ?", transaction.transactionId());
        clearInvocations(authorizationPort);
        var second = mvc.get().uri(path).with(agent()).exchange();

        assertThat(second).hasStatus(HttpStatus.OK);
        assertThat(second).bodyJson().extractingPath("$.items[0].amount").asNumber().isEqualTo(1250.5);
        verify(authorizationPort, times(1)).check(any());
        assertThat(readAudits()).isEqualTo(auditBefore + 2);
        assertThat(cachedPages()).isPositive();

        // A cached page is still refused once the caller loses access.
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, AGENT, UserRole.AGENT, UserAccountStatus.DISABLED, null, Instant.now()));
        assertThat(mvc.get().uri(path).with(agent()).exchange()).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    @Order(2)
    void anotherAgentNeverGetsTheCachedPage() {
        UUID clientId = persistClient(AGENT);
        UUID accountId = persistAccount(clientId);
        persistTransaction(clientId, accountId);
        String clientPath = "/api/v1/clients/" + clientId + "/transactions";
        String accountPath = "/api/v1/accounts/" + accountId + "/transactions";
        assertThat(mvc.get().uri(clientPath).with(agent()).exchange()).hasStatus(HttpStatus.OK);
        assertThat(mvc.get().uri(accountPath).with(agent()).exchange()).hasStatus(HttpStatus.OK);

        actingAs(OTHER_AGENT);

        assertThat(mvc.get().uri(clientPath).with(agent()).exchange()).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.get().uri(accountPath).with(agent()).exchange()).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    @Order(3)
    void theImporterClearsTheCacheAfterEachRun() {
        UUID clientId = persistClient(AGENT);
        UUID accountId = persistAccount(clientId);
        persistTransaction(clientId, accountId);
        String path = "/api/v1/clients/" + clientId + "/transactions";
        assertThat(mvc.get().uri(path).with(agent()).exchange()).bodyJson()
            .extractingPath("$.page.totalElements").asNumber().isEqualTo(1);
        persistTransaction(clientId, accountId);
        assertThat(mvc.get().uri(path).with(agent()).exchange()).as("still the cached page").bodyJson()
            .extractingPath("$.page.totalElements").asNumber().isEqualTo(1);

        importer.runImport();

        assertThat(mvc.get().uri(path).with(agent()).exchange()).bodyJson()
            .extractingPath("$.page.totalElements").asNumber().isEqualTo(2);
    }

    @Test
    @Order(4)
    void withValkeyDownPagesStillLoadFromAurora() {
        UUID clientId = persistClient(AGENT);
        UUID accountId = persistAccount(clientId);
        BankTransaction transaction = persistTransaction(clientId, accountId);
        VALKEY.stop();

        var list = mvc.get().uri("/api/v1/clients/" + clientId + "/transactions").with(agent()).exchange();
        var again = mvc.get().uri("/api/v1/accounts/" + accountId + "/transactions").with(agent()).exchange();
        importer.runImport();

        assertThat(list).hasStatus(HttpStatus.OK);
        assertThat(list).bodyJson().extractingPath("$.items[0].transactionId").asString()
            .isEqualTo(transaction.transactionId().toString());
        assertThat(again).hasStatus(HttpStatus.OK);
    }

    private long cachedPages() {
        try (RedisClient client = RedisClient.create("redis://" + VALKEY.getHost() + ":" + VALKEY.getMappedPort(6379));
             StatefulRedisConnection<String, String> connection = client.connect()) {
            return connection.sync().keys("crm:client-management:transactions:*:*").size();
        }
    }

    private long readAudits() {
        Long count = jdbc.queryForObject("SELECT count(*) FROM transaction_read_audit_outbox WHERE outcome = 'SUCCEEDED'",
            Long.class);
        return count == null ? 0 : count;
    }

    private void actingAs(UUID user) {
        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, user, UserRole.AGENT, UserAccountStatus.ACTIVE, null, Instant.now()));
    }

    private UUID persistClient(UUID owner) {
        UUID clientId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber(String.format("+65%08d", Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L)),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        Client client = TestClients.create(new ClientId(clientId), LEGAL_ENTITY_ID, owner.toString(), profile, Instant.now());
        client.verify(owner.toString(), Instant.now());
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

    private static Path emptyInbox() {
        try {
            Path root = Files.createTempDirectory("crm-cache-it-bank-files");
            for (String folder : new String[] {"inbound", "processing", "processed", "failed"}) {
                Files.createDirectories(root.resolve(folder));
            }
            return root;
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static RequestPostProcessor agent() {
        var identity = new AccessTokenIdentity("agent-123", "refresh-family-123", Instant.now().minusSeconds(60),
            "test-frontend-client", Set.of("client-management/clients.read"));
        return authentication(new UsernamePasswordAuthenticationToken(identity, null,
            Set.of(new SimpleGrantedAuthority("SCOPE_client-management/clients.read"))));
    }
}
