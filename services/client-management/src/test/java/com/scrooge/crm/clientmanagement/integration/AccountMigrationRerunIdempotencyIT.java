package com.scrooge.crm.clientmanagement.integration;

import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.ACTIVE_ACCOUNT;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.AUDIT_PENDING;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.count;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.ensureClient;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.openSource;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.seedSource;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationManifest;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrator;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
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
 * Rehearsal of the required second consecutive run: the migrator must verify already-migrated rows
 * and rewrite nothing. Own containers so the first run's committed state is deterministic.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AccountMigrationRerunIdempotencyIT {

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
    void secondConsecutiveRunVerifiesWithoutRewritingAndDigestsStayStable() {
        ensureClient(clients);
        AccountMigrationManifest first = migrator.migrate(openSource(readonlyUrl));
        Map<String, Object> accountBefore = targetJdbc.queryForMap(
            "SELECT * FROM bank_account WHERE account_id = ?", ACTIVE_ACCOUNT);
        Map<String, Object> ledgerBefore = targetJdbc.queryForMap(
            "SELECT * FROM account_migration_ledger WHERE source_account_id = ?", ACTIVE_ACCOUNT);
        Map<String, Object> auditBefore = targetJdbc.queryForMap(
            "SELECT * FROM account_audit_outbox WHERE event_id = ?", AUDIT_PENDING);

        AccountMigrationManifest second = migrator.migrate(openSource(readonlyUrl));

        assertThat(second.accounts().migratedCount()).isZero();
        assertThat(second.accounts().verifiedCount()).isEqualTo(2);
        assertThat(second.audits().migratedCount()).isZero();
        assertThat(second.audits().verifiedCount()).isEqualTo(1);
        assertThat(second.reservations().migratedCount()).isZero();
        assertThat(second.reservations().verifiedCount()).isEqualTo(1);
        // Aggregate digests are identical across the two runs.
        assertThat(second.accounts().aggregateDigest()).isEqualTo(first.accounts().aggregateDigest());
        assertThat(second.audits().aggregateDigest()).isEqualTo(first.audits().aggregateDigest());
        // No duplicate rows were created.
        assertThat(count(targetJdbc, "SELECT count(*) FROM bank_account")).isEqualTo(2);
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_migration_ledger")).isEqualTo(2);
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_audit_outbox")).isEqualTo(1);
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_reservation_commit_outbox")).isEqualTo(1);
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_migration_outbox_ledger")).isEqualTo(2);
        // No previously verified row was mutated.
        assertThat(targetJdbc.queryForMap("SELECT * FROM bank_account WHERE account_id = ?", ACTIVE_ACCOUNT))
            .isEqualTo(accountBefore);
        assertThat(targetJdbc.queryForMap(
            "SELECT * FROM account_migration_ledger WHERE source_account_id = ?", ACTIVE_ACCOUNT))
            .isEqualTo(ledgerBefore);
        assertThat(targetJdbc.queryForMap("SELECT * FROM account_audit_outbox WHERE event_id = ?", AUDIT_PENDING))
            .isEqualTo(auditBefore);
    }
}
