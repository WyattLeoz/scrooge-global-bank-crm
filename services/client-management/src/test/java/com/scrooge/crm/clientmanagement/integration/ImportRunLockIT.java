package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.infrastructure.config.CoreBankingProperties;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportRunLock;
import com.scrooge.crm.importer.CoreBankingImportApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * PostgreSQL proof that one import runs at a time: while one runner holds the lock, another gets
 * nothing and its import is skipped without a run record, and the lock is free again once released.
 * Same context as {@link ImporterContextIsolationIT}, so the scheduled task's wiring is what runs.
 */
@SpringBootTest(classes = CoreBankingImportApplication.class,
    properties = "spring.flyway.enabled=true")
@ActiveProfiles({"test", "importer"})
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class ImportRunLockIT {

    @Autowired
    private ImportRunLock lock;

    @Autowired
    private CoreBankingImportService importer;

    @Autowired
    private CoreBankingProperties properties;

    @Autowired
    private JdbcTemplate jdbc;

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
    void anImportWhileAnotherHoldsTheLockIsSkippedWithoutARunRecord() {
        try (ImportRunLock.Held running = lock.tryAcquire(properties.sourceSystem(), properties.legalEntityId())
                .orElseThrow()) {
            assertThat(importer.importChanges()).isEmpty();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM client_management.import_run", Integer.class)).isZero();
    }
}
