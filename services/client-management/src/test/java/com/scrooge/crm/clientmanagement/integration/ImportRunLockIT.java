package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.infrastructure.bankfiles.BankFileImportService;
import com.scrooge.crm.clientmanagement.infrastructure.bankfiles.BankFileProperties;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportInvocation;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportRunLock;
import com.scrooge.crm.importer.CoreBankingImportApplication;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.FileSystemUtils;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * PostgreSQL proof that one import runs at a time: while one runner holds the lock, another gets
 * nothing and its import is skipped without a run record, and the lock is free again once released.
 * Two invocations racing for one bank file make one run of it. Same context as
 * {@link ImporterContextIsolationIT}, so the scheduled task's wiring is what runs.
 */
@SpringBootTest(classes = CoreBankingImportApplication.class,
    properties = "spring.flyway.enabled=true")
@ActiveProfiles({"test", "importer"})
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class ImportRunLockIT {

    private static final Path BANK_FILES = createDirectory();

    @DynamicPropertySource
    static void bankFiles(DynamicPropertyRegistry registry) {
        registry.add("crm.bank-files.directory", BANK_FILES::toString);
    }

    @Autowired
    private ImportRunLock lock;

    @Autowired
    private BankFileImportService importer;

    @Autowired
    private BankFileProperties properties;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyStore() throws IOException {
        FileSystemUtils.deleteRecursively(BANK_FILES);
        Files.createDirectories(BANK_FILES);
    }

    @Test
    void aSecondRunnerGetsNothingUntilTheFirstReleases() {
        try (ImportRunLock.Held first = lock.tryAcquire("CORE-BANK", "SG").orElseThrow()) {
            assertThat(lock.tryAcquire("CORE-BANK", "SG")).isEmpty();
            // Another legal entity's import is not held up.
            lock.tryAcquire("CORE-BANK", "HK").orElseThrow().close();
        }
        lock.tryAcquire("CORE-BANK", "SG").orElseThrow().close();
    }

    @Test
    void anImportWhileAnotherHoldsTheLockIsSkippedWithoutARunRecord() throws IOException {
        dropFile("transactions_2026-11-02T0900.csv");
        try (ImportRunLock.Held running = lock.tryAcquire(properties.sourceSystem(), properties.legalEntityId())
                .orElseThrow()) {
            ImportInvocation skipped = importer.importFiles();
            assertThat(skipped.lockHeldElsewhere()).isTrue();
            assertThat(skipped.runs()).isEmpty();
            assertThat(skipped.exitStatus()).isZero();
        }
        assertThat(runCount("transactions_2026-11-02T0900.csv")).isZero();
        assertThat(BANK_FILES.resolve("inbound/transactions_2026-11-02T0900.csv")).exists();
    }

    @Test
    void twoInvocationsForOneFileMakeOneRun() throws Exception {
        dropFile("transactions_2026-11-02T0915.csv");
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<CompletableFuture<ImportInvocation>> invocations = List.of(
                CompletableFuture.supplyAsync(() -> awaitThenImport(start), pool),
                CompletableFuture.supplyAsync(() -> awaitThenImport(start), pool));
            start.countDown();
            List<ImportInvocation> results = invocations.stream().map(CompletableFuture::join).toList();

            // One invocation imports the file; the other either found the lock held or, starting
            // after the first finished, an empty inbox. Neither records a second run.
            assertThat(results.stream().mapToInt(result -> result.runs().size()).sum()).isEqualTo(1);
            assertThat(results).allSatisfy(result -> assertThat(result.exitStatus()).isZero());
        }
        assertThat(runCount("transactions_2026-11-02T0915.csv")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM client_management.import_run WHERE file_name = ?",
            String.class, "transactions_2026-11-02T0915.csv"))
            .isEqualTo(ImportRunStatus.SUCCEEDED.name());
        assertThat(BANK_FILES.resolve("inbound")).isEmptyDirectory();
    }

    private ImportInvocation awaitThenImport(CountDownLatch start) {
        try {
            start.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
        return importer.importFiles();
    }

    private void dropFile(String name) throws IOException {
        Path inbound = Files.createDirectories(BANK_FILES.resolve("inbound"));
        // A header and an empty trailer: a valid file with no record, so no client or account is needed.
        Files.writeString(inbound.resolve(name), String.join(",",
            "bank_transaction_id", "client_id", "account_id", "legal_entity_id", "type", "amount", "currency",
            "occurred_at", "status", "source_updated_at") + "\nTRAILER,0\n");
    }

    private int runCount(String fileName) {
        return jdbc.queryForObject("SELECT count(*) FROM client_management.import_run WHERE file_name = ?",
            Integer.class, fileName);
    }

    private static Path createDirectory() {
        try {
            return Files.createTempDirectory("crm-import-lock-it");
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
