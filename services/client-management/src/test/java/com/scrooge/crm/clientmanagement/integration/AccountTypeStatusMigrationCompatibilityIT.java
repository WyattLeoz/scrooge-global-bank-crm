package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * V35 adds the account type and status checks NOT VALID: accounts written at V34, the demo seed's
 * values and a stray legacy value alike, survive the upgrade unscanned; the previous release's insert
 * and soft delete keep working for every listed value; and a new value outside the lists is refused.
 */
@Testcontainers(disabledWithoutDocker = true)
class AccountTypeStatusMigrationCompatibilityIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    @Test
    void theAccountChecksArriveWithoutScanningOrBreakingThePreviousRelease() throws Exception {
        var database = ScratchDatabase.create("account_type_status_upgrade");
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        FluentConfiguration configuration = Flyway.configure().dataSource(source).defaultSchema("client_management")
            .schemas("client_management").locations("classpath:db/migration/client-management")
            .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
        configuration.target("34").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.url() + "?currentSchema=client_management",
            database.username(), database.password()));

        Instant at = Instant.parse("2026-11-03T01:00:00Z");
        UUID client = insertClient(jdbc, at);
        // What dev holds: the seed's Savings and Checking, Active and Pending, and the UI's other choices.
        UUID seeded = previousReleaseInsertsAccount(jdbc, client, "Savings", "Active", at);
        UUID pending = previousReleaseInsertsAccount(jdbc, client, "Checking", "Pending", at);
        // A value the previous API accepted but nothing offers. It must survive the upgrade untouched.
        UUID legacy = previousReleaseInsertsAccount(jdbc, client, "Fixed Deposit", "Dormant", at);

        // Up to V38: V39 (an NRIC/FIN on every live client) would refuse this test's client, which has none.
        configuration.target("38").load().migrate();

        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM flyway_schema_history WHERE version IS NOT NULL",
            Integer.class)).isGreaterThanOrEqualTo(35);
        assertThat(jdbc.queryForMap("SELECT account_type, account_status FROM bank_account WHERE account_id = ?", legacy))
            .containsEntry("account_type", "Fixed Deposit").containsEntry("account_status", "Dormant");
        assertThat(jdbc.queryForList("""
            SELECT c.convalidated FROM pg_constraint c
            WHERE c.conname IN ('ck_bank_account_type', 'ck_bank_account_status')""", Boolean.class))
            .containsExactly(false, false);

        // The previous release's writes keep working for every listed value.
        for (String type : new String[] {"Savings", "Checking", "Business"}) {
            for (String status : new String[] {"Active", "Inactive", "Pending"}) {
                previousReleaseInsertsAccount(jdbc, client, type, status, at.plusSeconds(60));
            }
        }
        previousReleaseSoftDeletesAccount(jdbc, seeded, at.plusSeconds(120));
        previousReleaseSoftDeletesAccount(jdbc, pending, at.plusSeconds(120));

        // And anything else is refused from now on.
        assertThatThrownBy(() -> previousReleaseInsertsAccount(jdbc, client, "Current", "Active", at))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> previousReleaseInsertsAccount(jdbc, client, "Savings", "ACTIVE", at))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static UUID insertClient(JdbcTemplate jdbc, Instant at) {
        UUID clientId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO client (record_id, client_id, legal_entity_id, owning_agent_id, first_name, last_name,
                date_of_birth, gender, email_normalized, phone_canonical, address, city, state, country, postal_code,
                lifecycle, verification_status, created_at, updated_at, record_version)
            VALUES (?, ?, ?, 'agent-1', 'Jane', 'Tan', DATE '1990-01-15', 'FEMALE', 'jane@example.com', '+6581000001',
                '10 Marina Boulevard', 'Singapore', 'Singapore', 'Singapore', '018983', 'INACTIVE', 'UNVERIFIED', ?, ?, 0)
            """, UUID.randomUUID(), clientId, ENTITY, Timestamp.from(at), Timestamp.from(at));
        return clientId;
    }

    /** The columns the previous release's {@code Account} maps, as Hibernate inserts them. */
    private static UUID previousReleaseInsertsAccount(JdbcTemplate jdbc, UUID clientId, String type, String status,
        Instant at) {
        UUID accountId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO bank_account (account_id, client_id, legal_entity_id, account_type, account_status, opening_date,
                initial_deposit, currency, branch_id, created_at, deleted_at, record_version)
            VALUES (?, ?, ?, ?, ?, DATE '2026-09-12', 100.0000, 'SGD', 'SG-CBD-01', ?, NULL, 0)
            """, accountId, clientId, ENTITY, type, status, Timestamp.from(at));
        return accountId;
    }

    private static void previousReleaseSoftDeletesAccount(JdbcTemplate jdbc, UUID accountId, Instant at) {
        jdbc.update("UPDATE bank_account SET deleted_at = ?, record_version = record_version + 1 WHERE account_id = ?",
            Timestamp.from(at), accountId);
    }
}
