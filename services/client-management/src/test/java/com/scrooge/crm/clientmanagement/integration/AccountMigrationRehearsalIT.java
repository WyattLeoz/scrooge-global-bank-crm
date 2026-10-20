package com.scrooge.crm.clientmanagement.integration;

import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.ACCOUNT_AGGREGATE_DIGEST;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.ACTIVE_ACCOUNT;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.AUDIT_SOURCE_AGGREGATE_DIGEST;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.AUDIT_TARGET_AGGREGATE_DIGEST;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.CLIENT_ID;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.DELETED_ACCOUNT;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.ENTITY;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.RESERVATION_SOURCE_AGGREGATE_DIGEST;
import static com.scrooge.crm.clientmanagement.integration.AccountMigrationRehearsalSupport.RESERVATION_TARGET_AGGREGATE_DIGEST;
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
 * Task 6.1 rehearsal against production-shaped, non-production data in two real databases: a
 * read-only Account Management source container seeded from the committed fixture, and the combined
 * Client Management target container. Docker-dependent: skipped when no container runtime is
 * available and reported as pending, never as passed.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AccountMigrationRehearsalIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> TARGET = new PostgreSQLContainer<>("postgres:18.6-alpine");

    @Container
    static final PostgreSQLContainer<?> SOURCE = new PostgreSQLContainer<>("postgres:18.6-alpine");

    static String readonlyUrl;
    static JdbcTemplate sourceJdbc;

    @Autowired
    ClientRepository clients;

    @Autowired
    AccountMigrator migrator;

    @Autowired
    JdbcTemplate targetJdbc;

    @BeforeAll
    static void seed() throws Exception {
        readonlyUrl = seedSource(SOURCE);
        sourceJdbc = AccountMigrationRehearsalSupport.admin(SOURCE);
    }

    @Test
    void migratesProductionShapePreservingIdentifiersLifecycleVersionsCurrencyAndOutboxes() {
        ensureClient(clients);
        AccountMigrationManifest manifest = migrator.migrate(openSource(readonlyUrl));

        assertThat(manifest.accounts().sourceCount()).isEqualTo(2);
        assertThat(manifest.accounts().migratedCount()).isEqualTo(2);
        assertThat(manifest.audits().sourceCount()).isEqualTo(1);
        assertThat(manifest.audits().migratedCount()).isEqualTo(1);
        assertThat(manifest.reservations().sourceCount()).isEqualTo(1);
        assertThat(manifest.reservations().migratedCount()).isEqualTo(1);
        assertThat(manifest.notifications().sourceCount()).isZero();

        Map<String, Object> active = targetJdbc.queryForMap(
            "SELECT * FROM bank_account WHERE account_id = ?", ACTIVE_ACCOUNT);
        assertThat(active.get("client_id")).isEqualTo(CLIENT_ID);
        assertThat(active.get("legal_entity_id")).isEqualTo(ENTITY);
        assertThat(active.get("account_status")).isEqualTo("Active");
        assertThat(active.get("currency")).isEqualTo("SGD");
        assertThat(active.get("record_version")).isEqualTo(0L);
        assertThat(active.get("deleted_at")).isNull();

        Map<String, Object> deleted = targetJdbc.queryForMap(
            "SELECT * FROM bank_account WHERE account_id = ?", DELETED_ACCOUNT);
        assertThat(deleted.get("record_version")).isEqualTo(4L);
        assertThat(deleted.get("deleted_at")).isNotNull();

        assertThat(count(targetJdbc, "SELECT count(*) FROM bank_account")).isEqualTo(2);
        assertThat(count(sourceJdbc, "SELECT count(*) FROM bank_account WHERE deleted_at IS NOT NULL"))
            .isEqualTo(count(targetJdbc, "SELECT count(*) FROM bank_account WHERE deleted_at IS NOT NULL"));

        // Three independent computations of the same aggregate digest must agree: the manifest
        // (Java per-record SHA-256), the identical SQL expression on the source and target
        // databases, and a hand-computed shasum. This is the rehearsal's digest evidence.
        String sqlDigest = sourceJdbc.queryForObject(ACCOUNT_AGGREGATE_DIGEST, String.class);
        assertThat(targetJdbc.queryForObject(ACCOUNT_AGGREGATE_DIGEST, String.class)).isEqualTo(sqlDigest);
        assertThat(manifest.accounts().aggregateDigest())
            .isEqualTo("95e69805f9e8d7ec81fd23a77e3b1a0ce722975e86816d9d6c5b3afb3e27b567")
            .isEqualTo(sqlDigest);
        assertThat(manifest.audits().aggregateDigest())
            .isEqualTo(sourceJdbc.queryForObject(AUDIT_SOURCE_AGGREGATE_DIGEST, String.class))
            .isEqualTo(targetJdbc.queryForObject(AUDIT_TARGET_AGGREGATE_DIGEST, String.class));
        assertThat(manifest.reservations().aggregateDigest())
            .isEqualTo(sourceJdbc.queryForObject(RESERVATION_SOURCE_AGGREGATE_DIGEST, String.class))
            .isEqualTo(targetJdbc.queryForObject(RESERVATION_TARGET_AGGREGATE_DIGEST, String.class));
        assertThat(manifest.notifications().aggregateDigest())
            .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");

        // Only undelivered intent is copied; already-delivered history stays in the retired source.
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_audit_outbox WHERE delivery_status = 'PENDING'"))
            .isEqualTo(1);
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_audit_outbox WHERE delivery_status = 'DELIVERED'"))
            .isZero();
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_reservation_commit_outbox WHERE completed_at IS NULL"))
            .isEqualTo(1);
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_migration_ledger")).isEqualTo(2);
        assertThat(count(targetJdbc, "SELECT count(*) FROM account_migration_outbox_ledger")).isEqualTo(2);
    }
}
