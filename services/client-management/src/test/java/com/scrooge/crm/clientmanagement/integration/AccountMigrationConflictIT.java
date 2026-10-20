package com.scrooge.crm.clientmanagement.integration;

import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.ACTIVE_ACCOUNT;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.CLIENT_ID;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.ENTITY;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.count;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.ensureClient;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.openSource;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.seedSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException;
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
 * Rehearsal of the required conflict rule: a conflicting target row aborts the migration and reports
 * its identifier without overwriting anything. Own containers so the pre-existing target row is the
 * only target state at the start of the run.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AccountMigrationConflictIT {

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
    void conflictingTargetRowAbortsReportsIdentifierAndNeverOverwrites() {
        ensureClient(clients);
        // A target row exists with the same identifier but different content and no ledger entry.
        targetJdbc.update("""
            INSERT INTO bank_account (account_id, client_id, legal_entity_id, account_type, account_status,
                opening_date, initial_deposit, currency, branch_id, created_at, deleted_at, record_version)
            VALUES (?, ?, ?, 'Savings', 'Frozen', '2020-01-01', 1.0000, 'SGD', 'SG-99', '2020-01-01T00:00:00Z', NULL, 0)
            """, ACTIVE_ACCOUNT, CLIENT_ID, ENTITY);

        assertThatThrownBy(() -> migrator.migrate(openSource(readonlyUrl)))
            .isInstanceOf(AccountMigrationConflictException.class)
            .satisfies(exception -> assertThat(((AccountMigrationConflictException) exception).identifier())
                .isEqualTo(ACTIVE_ACCOUNT.toString()));

        // The conflicting row was not overwritten and no partial migration was applied.
        Map<String, Object> row = targetJdbc.queryForMap(
            "SELECT * FROM bank_account WHERE account_id = ?", ACTIVE_ACCOUNT);
        assertThat(row.get("account_status")).isEqualTo("Frozen");
        assertThat(row.get("branch_id")).isEqualTo("SG-99");
        assertThat(count(targetJdbc, "SELECT count(*) FROM bank_account")).isEqualTo(1);
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_migration_ledger")).isZero();
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_audit_outbox")).isZero();
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_reservation_commit_outbox")).isZero();
    }
}
