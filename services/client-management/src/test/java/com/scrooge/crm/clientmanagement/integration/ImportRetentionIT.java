package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpoint;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRejection;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRejectionRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRetentionService;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunRepository;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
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
 * Docker-backed proof that the 30-day retention sweep deletes only expired operational import data.
 * Transactions, the import checkpoint, and the import audit outbox survive the purge.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class ImportRetentionIT {

    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final ImportRunRepository runs;
    private final ImportRejectionRepository rejections;
    private final ImportCheckpointRepository checkpoints;
    private final ImportAuditOutboxRepository importAudits;
    private final ImportRetentionService retentionService;
    private final JdbcTemplate jdbc;

    @Autowired
    ImportRetentionIT(
        ClientRepository clients,
        AccountRepository accounts,
        ImportRunRepository runs,
        ImportRejectionRepository rejections,
        ImportCheckpointRepository checkpoints,
        ImportAuditOutboxRepository importAudits,
        ImportRetentionService retentionService,
        JdbcTemplate jdbc
    ) {
        this.clients = clients;
        this.accounts = accounts;
        this.runs = runs;
        this.rejections = rejections;
        this.checkpoints = checkpoints;
        this.importAudits = importAudits;
        this.retentionService = retentionService;
        this.jdbc = jdbc;
    }

    @Test
    void purgeDeletesOnlyExpiredOperationalImportData() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId, "SGD");

        // An expired run (> 30 days old) with an expired rejection.
        Instant old = Instant.now().minus(Duration.ofDays(31));
        ImportRun expiredRun = runs.saveAndFlush(new ImportRun(SOURCE, ENTITY, null, old));
        ImportRejection expiredRejection = rejections.saveAndFlush(new ImportRejection(
            expiredRun.runId(), SOURCE, ENTITY, "BTX-OLD", TransactionRejectionReason.INVALID_MONEY.name(),
            "invalid", null, old));

        // A committed transaction, a checkpoint, and an import audit event must survive.
        insertTransaction(clientId, accountId, "BTX-KEEP");
        checkpoints.saveAndFlush(new ImportCheckpoint(SOURCE, ENTITY, Instant.now()));
        ImportAuditOutbox audit = importAudits.saveAndFlush(new ImportAuditOutbox(UUID.randomUUID(),
            "retention-op-1", "corr-1", "SYSTEM", expiredRun.runId(), ImportAuditAction.TRANSACTION_IMPORT_RUN,
            ImportAuditOutcome.SUCCEEDED, null, old));

        int purged = retentionService.purgeExpired();

        assertThat(purged).isGreaterThanOrEqualTo(1);
        assertThat(runs.findById(expiredRun.runId())).isEmpty();
        assertThat(rejections.findById(expiredRejection.rejectionId())).isEmpty();
        // Preserved: transaction history, resume state, and immutable audit intent.
        assertThat(jdbc.queryForObject(
            "SELECT count(*) FROM bank_transaction WHERE bank_transaction_id = 'BTX-KEEP'", Long.class))
            .isEqualTo(1L);
        assertThat(checkpoints.findBySourceSystemAndLegalEntityId(SOURCE, ENTITY)).isPresent();
        assertThat(importAudits.findById(audit.eventId())).isPresent();
    }

    private void insertTransaction(UUID clientId, UUID accountId, String bankTransactionId) {
        jdbc.update("""
            INSERT INTO bank_transaction (transaction_id, source_system, bank_transaction_id, client_id, account_id,
                legal_entity_id, type, amount, currency, occurred_at, status, imported_at)
            VALUES (?, ?, ?, ?, ?, ?, 'DEPOSIT', 10.0000, 'SGD', NOW() - INTERVAL '1 hour', 'PENDING', NOW())
            """, UUID.randomUUID(), SOURCE, bankTransactionId, clientId, accountId, ENTITY);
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
