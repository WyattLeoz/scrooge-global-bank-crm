package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ConcurrentImportException;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpoint;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunRepository;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePage;
import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Docker-backed proof that only one run advances a source checkpoint at a time. Two concurrent pages
 * requested from the same committed cursor serialize on the row-locked checkpoint; exactly one
 * advances it, and the loser commits nothing.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class ImportConcurrencyIT {

    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final ImportRunRepository runs;
    private final ImportCheckpointRepository checkpoints;
    private final ImportPageProcessor pageProcessor;
    private final JdbcTemplate jdbc;

    @Autowired
    ImportConcurrencyIT(
        ClientRepository clients,
        AccountRepository accounts,
        ImportRunRepository runs,
        ImportCheckpointRepository checkpoints,
        ImportPageProcessor pageProcessor,
        JdbcTemplate jdbc
    ) {
        this.clients = clients;
        this.accounts = accounts;
        this.runs = runs;
        this.checkpoints = checkpoints;
        this.pageProcessor = pageProcessor;
        this.jdbc = jdbc;
    }

    @Test
    void concurrentRunsAdvanceTheCheckpointExactlyOnce() throws Exception {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId, "SGD");
        UUID runId = newRun();
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = executor.submit(page(runId, barrier, clientId, accountId, "BTX-C1"));
            Future<Boolean> second = executor.submit(page(runId, barrier, clientId, accountId, "BTX-C2"));

            boolean firstCommitted = first.get();
            boolean secondCommitted = second.get();

            assertThat(firstCommitted ^ secondCommitted).as("exactly one run commits").isTrue();
        } finally {
            executor.shutdownNow();
        }

        // The rejected page committed nothing of its own, so only the winner's transaction exists.
        Long total = jdbc.queryForObject(
            "SELECT count(*) FROM bank_transaction WHERE bank_transaction_id IN ('BTX-C1', 'BTX-C2')", Long.class);
        assertThat(total).isEqualTo(1L);
        assertThat(committedCursor()).isEqualTo("cursor-contended");
        assertThat(firstId).isNotNull();
        assertThat(secondId).isNotNull();
    }

    private Callable<Boolean> page(UUID runId, CyclicBarrier barrier, UUID clientId, UUID accountId, String key) {
        return () -> {
            barrier.await();
            try {
                pageProcessor.commitPage(runId, null,
                    new SourceChangePage(List.of(source(clientId, accountId, key)), List.of(), "cursor-contended", true), 0);
                return true;
            } catch (ConcurrentImportException loser) {
                return false;
            }
        };
    }

    private UUID newRun() {
        // Pre-create the checkpoint so the concurrent path never races on first-use insertion; both
        // transactions must therefore contend on the same locked row.
        checkpoints.saveAndFlush(new ImportCheckpoint(SOURCE, ENTITY, Instant.now()));
        return runs.saveAndFlush(new ImportRun(SOURCE, ENTITY, null, Instant.now())).runId();
    }

    private String committedCursor() {
        return jdbc.queryForObject(
            "SELECT committed_cursor FROM import_checkpoint WHERE source_system = ? AND legal_entity_id = ?",
            String.class, SOURCE, ENTITY);
    }

    private static SourceTransaction source(UUID clientId, UUID accountId, String bankTransactionId) {
        Instant instant = Instant.now().minusSeconds(3600);
        return new SourceTransaction(SOURCE, bankTransactionId, clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", instant, TransactionStatus.PENDING, instant);
    }

    private UUID persistClient() {
        UUID clientId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber(uniquePhone()),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        clients.saveAndFlush(Client.create(new ClientId(clientId), ENTITY, UUID.randomUUID().toString(), profile,
            Instant.now()));
        return clientId;
    }

    private static String uniquePhone() {
        long suffix = Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L;
        return String.format("+65%08d", suffix);
    }

    private UUID persistAccount(UUID clientId, String currency) {
        Account account = new Account(UUID.randomUUID(), clientId, ENTITY, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), currency, "SG-01", Instant.now());
        return accounts.saveAndFlush(account).accountId();
    }
}
