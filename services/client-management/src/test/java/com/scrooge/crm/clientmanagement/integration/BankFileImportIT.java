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
import com.scrooge.crm.clientmanagement.infrastructure.bankfiles.BankFileImportService;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportInvocation;
import com.scrooge.crm.importer.CoreBankingImportApplication;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Every demo bank file, as the scheduled import task reads them: all fixtures dropped into a local
 * inbox and imported by one invocation against PostgreSQL. {@code manifest.json} holds the expected
 * outcome of each, so the fixtures, the manifest and the importer cannot drift apart. Checks the
 * {@code import_run} rows, rejection line numbers and fields, the stored transactions, where each
 * file was filed, and the import audit outbox evidence.
 */
@SpringBootTest(classes = CoreBankingImportApplication.class,
    properties = "spring.flyway.enabled=true")
@ActiveProfiles({"test", "importer"})
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class BankFileImportIT {

    private static final Path FIXTURES = Path.of("demo/transaction-scenarios");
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
    void everyFixtureEndsAsTheManifestSays() throws IOException {
        JsonNode manifest = new ObjectMapper().readTree(Files.readString(FIXTURES.resolve("manifest.json")));
        seedOwner(UUID.fromString(manifest.get("clientId").asString()),
            UUID.fromString(manifest.get("accountId").asString()), manifest.get("legalEntityId").asString());
        List<String> fixtures = dropFixtures();

        ImportInvocation invocation = importer.importFiles();

        assertThat(invocation.lockHeldElsewhere()).isFalse();
        assertThat(invocation.runs()).hasSize(fixtures.size());
        assertThat(invocation.exitStatus()).as("some fixtures fail on purpose").isEqualTo(1);
        assertThat(BANK_FILES.resolve("inbound")).isEmptyDirectory();
        assertThat(BANK_FILES.resolve("processing")).isEmptyDirectory();

        for (JsonNode expected : manifest.get("freshImportExpectations")) {
            String fixture = expected.get("fixture").asString();
            Map<String, Object> run = run(fixture);
            assertThat(run).as(fixture)
                .containsEntry("status", expected.get("status").asString())
                .containsEntry("processed_count", expected.get("processed").asInt())
                .containsEntry("accepted_count", expected.get("accepted").asInt())
                .containsEntry("rejected_count", expected.get("rejected").asInt())
                .containsEntry("file_format", expected.get("fileFormat").asString())
                .containsEntry("expected_record_count", expected.get("expectedRecordCount").asInt())
                .containsEntry("failure_stage", null)
                .containsEntry("failed_page_index", null);
            assertThat((String) run.get("file_sha256")).as(fixture).matches("[0-9a-f]{64}");
            assertFiledIn(fixture, "FAILED".equals(expected.get("status").asString()) ? "failed" : "processed");
            if (expected.has("rejections")) {
                assertRejections((UUID) run.get("run_id"), expected.get("rejections"));
            }
        }

        for (JsonNode expected : manifest.get("fileFailureExpectations")) {
            String fixture = expected.get("fixture").asString();
            Map<String, Object> run = run(fixture);
            JsonNode line = expected.get("lineNumber");
            assertThat(run).as(fixture)
                .containsEntry("status", expected.get("status").asString())
                .containsEntry("failure_stage", expected.get("stage").asString())
                .containsEntry("failure_category", expected.get("category").asString())
                .containsEntry("file_format", expected.get("fileFormat").asString())
                .containsEntry("failed_line_number", line.isNull() ? null : line.asInt())
                .containsEntry("processed_count", 0)
                .containsEntry("failed_page_index", null);
            assertThat(count("import_rejection WHERE run_id = ?", run.get("run_id"))).as(fixture).isZero();
            assertFiledIn(fixture, "failed");
            assertThat(resultBeside(fixture, "failed")).as(fixture)
                .contains(expected.get("category").asString()).contains("\"status\":\"FAILED\"");
        }

        JsonNode change = manifest.get("statusChangeSequence");
        int processed = 0;
        for (JsonNode fixture : change.get("fixtures")) {
            Map<String, Object> run = run(fixture.asString());
            assertThat(run).containsEntry("status", "SUCCEEDED");
            processed += (Integer) run.get("processed_count");
        }
        assertThat(processed).isEqualTo(change.get("processed").asInt());
        assertThat(count("bank_transaction WHERE bank_transaction_id LIKE 'DUMMY-CHANGE-%'"))
            .isEqualTo(change.get("storedTransactions").asLong());
        change.get("finalStatuses").properties().forEach(entry -> assertThat(jdbc.queryForObject(
            "SELECT status FROM bank_transaction WHERE bank_transaction_id = ?", String.class, entry.getKey()))
            .as(entry.getKey()).isEqualTo(entry.getValue().asString()));

        JsonNode duplicate = manifest.get("duplicateExpectation");
        Map<String, Object> skipped = run(duplicate.get("fixture").asString());
        UUID original = (UUID) run(duplicate.get("after").asString()).get("run_id");
        assertThat(skipped)
            .containsEntry("status", "SKIPPED")
            .containsEntry("failure_stage", "VALIDATE")
            .containsEntry("failure_category", "DUPLICATE_FILE")
            .containsEntry("failure_detail", "same SHA-256 as run " + original)
            .containsEntry("failed_line_number", null)
            .containsEntry("processed_count", 0);
        assertThat(skipped.get("file_sha256")).isEqualTo(run(duplicate.get("after").asString()).get("file_sha256"));
        assertFiledIn(duplicate.get("fixture").asString(), "processed");
        assertThat(resultBeside(duplicate.get("fixture").asString(), "processed")).contains("SKIPPED");

        // 12 from 01, 2 from 02 and 2 from 08: the duplicate wrote nothing.
        assertThat(count("bank_transaction")).isEqualTo(16);

        assertAuditEvidence(skipped, original);
    }

    private void assertRejections(UUID runId, JsonNode expected) {
        List<Map<String, Object>> rejections = jdbc.queryForList("""
            SELECT line_number, reason_code, field_name, source_record_key, redacted_payload
            FROM import_rejection WHERE run_id = ? ORDER BY line_number""", runId);
        assertThat(rejections).hasSize(expected.size());
        for (int i = 0; i < expected.size(); i++) {
            JsonNode want = expected.get(i);
            Map<String, Object> got = rejections.get(i);
            assertThat(got.get("line_number")).isEqualTo(want.get("lineNumber").asInt());
            assertThat(got.get("reason_code")).isEqualTo(want.get("reasonCode").asString());
            assertThat(got.get("field_name")).isEqualTo(want.get("fieldName").isNull() ? null : want.get("fieldName").asString());
            assertThat(got.get("redacted_payload")).isNull();
        }
    }

    /** One start and one completion per run; SKIPPED reaches the outbox as itself. No record value appears. */
    private void assertAuditEvidence(Map<String, Object> skipped, UUID original) {
        assertThat(count("import_audit_outbox")).isEqualTo(2 * count("import_run"));
        Map<String, Object> skippedOutcome = jdbc.queryForMap("""
            SELECT outcome, reason_category, sanitized_payload::text AS payload FROM import_audit_outbox
            WHERE operation_id = ?""", "import-run:" + skipped.get("run_id") + ":completed");
        assertThat(skippedOutcome).containsEntry("outcome", "SKIPPED").containsEntry("reason_category", "DUPLICATE_FILE");
        assertThat((String) skippedOutcome.get("payload")).contains("\"sha256\"").contains("11-duplicate.csv");

        UUID partialRun = (UUID) run("02-partially-successful.csv").get("run_id");
        String partial = jdbc.queryForObject("""
            SELECT sanitized_payload::text FROM import_audit_outbox WHERE operation_id = ?""", String.class,
            "import-run:" + partialRun + ":completed");
        assertThat(partial).contains("\"rejectionsByReason\"").contains("\"firstRejections\"")
            .contains("\"line\": 10").contains("\"MALFORMED_LINE\"").contains("\"expectedRecordCount\": 9");

        String started = jdbc.queryForObject("""
            SELECT sanitized_payload::text FROM import_audit_outbox WHERE operation_id = ?""", String.class,
            "import-run:" + original + ":started");
        assertThat(started).contains("\"fileName\": \"01-successful.csv\"").contains("\"sizeBytes\"");

        for (String payload : jdbc.queryForList("SELECT sanitized_payload::text FROM import_audit_outbox", String.class)) {
            assertThat(payload).doesNotContain("11111111-1111-4111-8111-111111111111")
                .doesNotContain("125.50").doesNotContain("DUMMY-");
        }
    }

    private Map<String, Object> run(String fixture) {
        return jdbc.queryForMap("SELECT * FROM import_run WHERE file_name = ?", fixture);
    }

    private long count(String from, Object... args) {
        return jdbc.queryForObject("SELECT count(*) FROM " + from, Long.class, args);
    }

    private void assertFiledIn(String fixture, String folder) throws IOException {
        assertThat(find(folder, fixture)).as("%s is under %s/", fixture, folder).isPresent();
        String other = folder.equals("failed") ? "processed" : "failed";
        assertThat(find(other, fixture)).as("%s is not under %s/", fixture, other).isEmpty();
    }

    /** The {@code .result.json} beside a filed fixture; it must exist. */
    private String resultBeside(String fixture, String folder) throws IOException {
        Path result = find(folder, fixture + ".result.json")
            .orElseThrow(() -> new AssertionError("no result beside " + fixture + " in " + folder + "/"));
        return Files.readString(result);
    }

    private static Optional<Path> find(String folder, String name) throws IOException {
        Path root = BANK_FILES.resolve(folder);
        if (!Files.isDirectory(root)) {
            return Optional.empty();
        }
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(path -> path.getFileName().toString().equals(name)).findFirst();
        }
    }

    private static List<String> dropFixtures() throws IOException {
        Path inbound = Files.createDirectories(BANK_FILES.resolve("inbound"));
        List<String> names = new ArrayList<>();
        try (Stream<Path> files = Files.list(FIXTURES)) {
            for (Path fixture : files.sorted().toList()) {
                String name = fixture.getFileName().toString();
                if (name.matches("[0-9]{2}[a-z]?-.*") && !name.startsWith("09-")) {
                    Files.copy(fixture, inbound.resolve(name));
                    names.add(name);
                }
            }
        }
        assertThat(names).hasSize(15);
        return names;
    }

    private void seedOwner(UUID clientId, UUID accountId, String entity) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Demo"), new PersonName("Customer"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("bank-files@example.com"), new PhoneNumber("+6591234500"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983"));
        clients.saveAndFlush(TestClients.create(new ClientId(clientId), entity, UUID.randomUUID().toString(), profile,
            Instant.now()));
        accounts.saveAndFlush(new Account(accountId, clientId, entity, "Savings", "Active",
            LocalDate.of(2026, 9, 12), new BigDecimal("10.0000"), "SGD", "SG-01", Instant.now()));
    }

    private static Path createDirectory() {
        try {
            return Files.createTempDirectory("crm-bank-file-import-it");
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
