package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.support.TestClients;
import static org.assertj.core.api.Assertions.assertThat;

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
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileParser;
import com.scrooge.crm.clientmanagement.infrastructure.bankfiles.BankFileImportService;
import com.scrooge.crm.importer.CoreBankingImportApplication;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * PostgreSQL proof that a bank file chunk commits whole or not at all. With chunks of two, the second
 * chunk holds a record dated in the future, which passes the field rules but fails the
 * {@code ck_bank_transaction_timestamps} check when it is saved. The first chunk stays committed
 * with its event; nothing of the second is kept; the run is {@code PARTIALLY_SUCCESSFUL}, failed at
 * {@code SAVE}; and the file goes back to the inbox. Trying it again cannot duplicate the first chunk.
 */
@SpringBootTest(classes = CoreBankingImportApplication.class,
    properties = {"spring.flyway.enabled=true", "crm.bank-files.chunk-size=2"})
@ActiveProfiles({"test", "importer"})
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class BankFileChunkAtomicityIT {

    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String FILE = "transactions_2026-11-02T0930.csv";
    private static final Path BANK_FILES = createDirectory();

    @DynamicPropertySource
    static void bankFiles(DynamicPropertyRegistry registry) {
        registry.add("crm.bank-files.directory", BANK_FILES::toString);
    }

    @Autowired private BankFileImportService importer;
    @Autowired private ClientRepository clients;
    @Autowired private AccountRepository accounts;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void aFailedChunkRollsBackAloneAndTheFileIsTriedAgain() throws IOException {
        UUID clientId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        seedOwner(clientId, accountId);
        String past = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString();
        String future = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString();
        Files.createDirectories(BANK_FILES.resolve("inbound"));
        Files.writeString(BANK_FILES.resolve("inbound").resolve(FILE), String.join("\n",
            BankFileParser.HEADER,
            record("CHUNK-1-A", clientId, accountId, past),
            record("CHUNK-1-B", clientId, accountId, past),
            record("CHUNK-2-A", clientId, accountId, past),
            record("CHUNK-2-FUTURE", clientId, accountId, future),
            "TRAILER,4") + "\n");

        ImportRunSummary first = importer.importFiles().runs().getFirst();

        assertThat(first.status()).isEqualTo(ImportRunStatus.PARTIALLY_SUCCESSFUL);
        Map<String, Object> run = jdbc.queryForMap("SELECT * FROM import_run WHERE run_id = ?", first.runId());
        assertThat(run)
            .containsEntry("processed_count", 2)
            .containsEntry("accepted_count", 2)
            .containsEntry("rejected_count", 0)
            .containsEntry("failure_stage", "SAVE")
            .containsEntry("failure_category", "INTERNAL_FAILURE")
            .containsEntry("failed_page_index", null)
            .containsEntry("expected_record_count", 4);
        assertThat((String) run.get("failure_detail")).endsWith("(chunk 2)").doesNotContain("CHUNK-2");
        assertThat(jdbc.queryForList("SELECT bank_transaction_id FROM bank_transaction WHERE client_id = ? "
            + "ORDER BY bank_transaction_id", String.class, clientId)).containsExactly("CHUNK-1-A", "CHUNK-1-B");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_event_outbox WHERE aggregate_id = ?",
            Long.class, first.runId())).isEqualTo(1);
        assertThat(BANK_FILES.resolve("inbound").resolve(FILE)).exists();
        assertThat(BANK_FILES.resolve("processing")).isEmptyDirectory();
        assertThat(jdbc.queryForObject("""
            SELECT outcome FROM import_audit_outbox WHERE operation_id = ?""", String.class,
            "import-run:" + first.runId() + ":completed")).isEqualTo("PARTIALLY_SUCCESSFUL");

        ImportRunSummary retry = importer.importFiles().runs().getFirst();

        assertThat(retry.runId()).isNotEqualTo(first.runId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bank_transaction WHERE client_id = ?", Long.class,
            clientId)).isEqualTo(2);
    }

    private static String record(String id, UUID clientId, UUID accountId, String at) {
        return String.join(",", id, clientId.toString(), accountId.toString(), ENTITY, "DEPOSIT", "10.00", "SGD", at,
            "COMPLETED", at);
    }

    private void seedOwner(UUID clientId, UUID accountId) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Chunk"), new PersonName("Owner"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("chunk-owner@example.com"), new PhoneNumber("+6591234501"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        clients.saveAndFlush(TestClients.create(new ClientId(clientId), ENTITY, UUID.randomUUID().toString(), profile,
            Instant.now()));
        accounts.saveAndFlush(new Account(accountId, clientId, ENTITY, "Savings", "Active",
            LocalDate.of(2026, 9, 12), new BigDecimal("10.0000"), "SGD", "SG-01", Instant.now()));
    }

    private static Path createDirectory() {
        try {
            return Files.createTempDirectory("crm-bank-file-chunk-it");
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
