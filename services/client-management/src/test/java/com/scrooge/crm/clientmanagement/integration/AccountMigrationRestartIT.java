package com.scrooge.crm.clientmanagement.integration;

import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.ACTIVE_ACCOUNT;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.AUDIT_PENDING;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.DELETED_ACCOUNT;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.RESERVATION_COMMAND;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.count;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.ensureClient;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.openSource;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.partialSnapshot;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.seedSource;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationManifest;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationSource;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrator;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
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
 * Rehearsal of the required interruption-and-restart rule: a run that committed only part of the
 * snapshot, then a restart over the full snapshot, must not duplicate, skip, or mutate a previously
 * verified row. Own containers so the partial first run's committed state is deterministic.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AccountMigrationRestartIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> TARGET = new PostgreSQLContainer<>("postgres:18.6-alpine");

    @Container
    static final PostgreSQLContainer<?> SOURCE = new PostgreSQLContainer<>("postgres:18.6-alpine");

    static String readonlyUrl;

    @Autowired
    ClientRepository clients;

    @Autowired
    AccountMigrator migrator;

    @Autowired
    JdbcTemplate targetJdbc;

    @BeforeAll
    static void seed() throws Exception {
        readonlyUrl = seedSource(SOURCE);
    }

    @Test
    void interruptionThenRestartCommitsRemainderWithoutDuplicatingSkippingOrMutatingVerifiedRows() {
        ensureClient(clients);
        // First run interrupted after committing only the active account (source subset).
        AccountMigrationSource partial = partialSnapshot(openSource(readonlyUrl), List.of(ACTIVE_ACCOUNT));
        AccountMigrationManifest first = migrator.migrate(partial);
        assertThat(first.accounts().migratedCount()).isEqualTo(1);
        assertThat(first.audits().migratedCount()).isEqualTo(1);
        assertThat(first.reservations().migratedCount()).isEqualTo(1);

        Map<String, Object> verifiedRow = targetJdbc.queryForMap(
            "SELECT * FROM bank_account WHERE account_id = ?", ACTIVE_ACCOUNT);
        Map<String, Object> verifiedLedger = targetJdbc.queryForMap(
            "SELECT * FROM account_migration_ledger WHERE source_account_id = ?", ACTIVE_ACCOUNT);
        Map<String, Object> verifiedAudit = targetJdbc.queryForMap(
            "SELECT * FROM account_audit_outbox WHERE event_id = ?", AUDIT_PENDING);
        Map<String, Object> verifiedReservation = targetJdbc.queryForMap(
            "SELECT * FROM account_reservation_commit_outbox WHERE command_id = ?", RESERVATION_COMMAND);
        List<Map<String, Object>> verifiedOutboxLedger = targetJdbc.queryForList(
            "SELECT * FROM account_migration_outbox_ledger ORDER BY source_row_type, source_row_id");

        // Restart over the full snapshot.
        AccountMigrationManifest restarted = migrator.migrate(openSource(readonlyUrl));

        // Exactly the missing account is migrated; the retained one is verified, not rewritten.
        assertThat(restarted.accounts().sourceCount()).isEqualTo(2);
        assertThat(restarted.accounts().migratedCount()).isEqualTo(1);
        assertThat(restarted.accounts().verifiedCount()).isEqualTo(1);
        assertThat(restarted.audits().migratedCount()).isZero();
        assertThat(restarted.audits().verifiedCount()).isEqualTo(1);
        assertThat(restarted.reservations().migratedCount()).isZero();
        assertThat(restarted.reservations().verifiedCount()).isEqualTo(1);
        assertThat(count(targetJdbc, "SELECT count(*) FROM bank_account")).isEqualTo(2);
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_migration_ledger")).isEqualTo(2);
        assertThat(count(targetJdbc, "SELECT count(*) FROM bank_account WHERE account_id = ?", DELETED_ACCOUNT))
            .isEqualTo(1);
        // The previously verified row and its ledger entry are byte-for-byte unchanged.
        assertThat(targetJdbc.queryForMap("SELECT * FROM bank_account WHERE account_id = ?", ACTIVE_ACCOUNT))
            .isEqualTo(verifiedRow);
        assertThat(targetJdbc.queryForMap(
            "SELECT * FROM account_migration_ledger WHERE source_account_id = ?", ACTIVE_ACCOUNT))
            .isEqualTo(verifiedLedger);
        assertThat(targetJdbc.queryForMap("SELECT * FROM account_audit_outbox WHERE event_id = ?", AUDIT_PENDING))
            .isEqualTo(verifiedAudit);
        assertThat(targetJdbc.queryForMap(
            "SELECT * FROM account_reservation_commit_outbox WHERE command_id = ?", RESERVATION_COMMAND))
            .isEqualTo(verifiedReservation);
        assertThat(targetJdbc.queryForList(
            "SELECT * FROM account_migration_outbox_ledger ORDER BY source_row_type, source_row_id"))
            .isEqualTo(verifiedOutboxLedger);
    }
}
