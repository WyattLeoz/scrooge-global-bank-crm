package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpoint;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ConcurrentImportException;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunRepository;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePage;
import com.scrooge.crm.clientmanagement.domain.importing.SourceRecordRejection;
import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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
 * Docker-backed proof that one page commits atomically: accepted rows, rejections, counts, the
 * business-event intent, and the advanced cursor are all present on success and all absent on a
 * database failure. A committed page replays safely because {@code (source_system,
 * bank_transaction_id)} is unique.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class ImportPageAtomicityIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    // A unique source per test method isolates the single-row (source_system, legal_entity)
    // checkpoint, since the Spring context and database are shared across test methods in a class.
    private final String sourceSystem = "CORE-BANK-" + UUID.randomUUID().toString().substring(0, 8);
    private final String nextCursor = "cursor-" + UUID.randomUUID().toString().substring(0, 8);

    private final ClientRepository clients;
    private final AccountRepository accounts;
    private final ImportRunRepository runs;
    private final ImportCheckpointRepository checkpoints;
    private final ImportPageProcessor pageProcessor;
    private final JdbcTemplate jdbc;

    @Autowired
    ImportPageAtomicityIT(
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
    void commitWritesRowsRejectionsEventAndCursorTogether() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId, "SGD");
        UUID runId = newRun();

        SourceChangePage page = new SourceChangePage(
            List.of(source(clientId, accountId, "BTX-A1")),
            List.of(new SourceRecordRejection("BTX-A2", TransactionRejectionReason.INVALID_MONEY, "invalid")),
            nextCursor, true);

        ImportPageProcessor.PageCommit commit = pageProcessor.commitPage(runId, null, page, 0);

        assertThat(commit.accepted()).isEqualTo(1);
        assertThat(commit.rejected()).isEqualTo(1);
        assertThat(count("bank_transaction", clientId)).isEqualTo(1);
        assertThat(count("import_rejection", runId)).isEqualTo(1);
        assertThat(count("business_event_outbox", runId)).isEqualTo(1);
        assertThat(committedCursor()).isEqualTo(nextCursor);
    }

    @Test
    void databaseFailureRollsBackRowsRejectionsEventAndCursorTogether() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId, "SGD");
        UUID runId = newRun();

        // The occurredAt instant is in the future, so the stored imported_at is earlier than
        // occurred_at and the ck_bank_transaction_timestamps check fails on flush. This injects a
        // database failure after record processing has begun but before the page commits.
        Instant future = Instant.now().plusSeconds(86_400);
        SourceTransaction invalid = new SourceTransaction(sourceSystem, "BTX-FAIL", clientId, accountId, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("5.0000"), "SGD", future, TransactionStatus.PENDING, future);
        SourceChangePage page = new SourceChangePage(List.of(invalid), List.of(), nextCursor, true);

        assertThatThrownBy(() -> pageProcessor.commitPage(runId, null, page, 0))
            .isInstanceOf(RuntimeException.class);

        assertThat(count("bank_transaction", clientId)).isZero();
        assertThat(count("import_rejection", runId)).isZero();
        assertThat(count("business_event_outbox", runId)).isZero();
        assertThat(committedCursor()).isNull();
    }

    @Test
    void replayAfterCommitCannotDuplicateRowsOrEvidence() {
        UUID clientId = persistClient();
        UUID accountId = persistAccount(clientId, "SGD");
        UUID runId = newRun();
        SourceChangePage page = new SourceChangePage(
            List.of(source(clientId, accountId, "BTX-REPLAY")), List.of(), nextCursor, false);

        pageProcessor.commitPage(runId, null, page, 0);

        assertThatThrownBy(() -> pageProcessor.commitPage(runId, null, page, 0))
            .isInstanceOf(ConcurrentImportException.class);
        assertThat(count("bank_transaction", clientId)).isEqualTo(1);
        assertThat(count("business_event_outbox", runId)).isEqualTo(1);
        assertThat(committedCursor()).isEqualTo(nextCursor);
    }

    private UUID newRun() {
        return runs.saveAndFlush(new ImportRun(sourceSystem, ENTITY, null, Instant.now())).runId();
    }

    private String committedCursor() {
        List<String> cursors = jdbc.queryForList(
            "SELECT committed_cursor FROM import_checkpoint WHERE source_system = ? AND legal_entity_id = ?",
            String.class, sourceSystem, ENTITY);
        return cursors.isEmpty() ? null : cursors.getFirst();
    }

    private long count(String table, UUID id) {
        String column = switch (table) {
            case "bank_transaction" -> "client_id";
            case "import_rejection" -> "run_id";
            // The business-event outbox identifies its run through the aggregate identity.
            case "business_event_outbox" -> "aggregate_id";
            default -> throw new IllegalArgumentException("unsupported table " + table);
        };
        Long value = jdbc.queryForObject(
            "SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Long.class, id);
        return value == null ? 0 : value;
    }

    private SourceTransaction source(UUID clientId, UUID accountId, String bankTransactionId) {
        Instant instant = Instant.now().minusSeconds(3600);
        return new SourceTransaction(sourceSystem, bankTransactionId, clientId, accountId, ENTITY,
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
