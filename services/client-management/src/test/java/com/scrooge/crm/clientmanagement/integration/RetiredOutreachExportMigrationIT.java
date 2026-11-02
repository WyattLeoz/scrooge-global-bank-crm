package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * V28 deletes every retired outreach export's client facts, expired or not, and keeps the receipts;
 * V29 drops both tables.
 */
@Testcontainers(disabledWithoutDocker = true)
class RetiredOutreachExportMigrationIT {
    @Test
    void v28ClearsEveryExportsClientFactsAndKeepsTheReceipts() throws Exception {
        var database = ScratchDatabase.create("retired_outreach_export");
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        var configuration = flyway(source);
        configuration.target("27").load().migrate();
        var jdbc = new JdbcTemplate(source);
        UUID expired = export(jdbc, "25 hours");
        UUID live = export(jdbc, "1 hour");

        assertThat(configuration.target("28").load().migrate().migrationsExecuted).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM client_management.outreach_snapshot_client", Long.class)).isZero();
        assertThat(jdbc.queryForList("SELECT snapshot_id FROM client_management.outreach_snapshot_receipt", UUID.class))
                .containsExactlyInAnyOrder(expired, live);
    }

    @Test
    void v29DropsBothTablesWithTheReceiptsV28Kept() throws Exception {
        var database = ScratchDatabase.create("dropped_outreach_export");
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        var configuration = flyway(source);
        configuration.target("27").load().migrate();
        var jdbc = new JdbcTemplate(source);
        export(jdbc, "1 hour");
        configuration.target("28").load().migrate();

        assertThat(configuration.target("29").load().migrate().migrationsExecuted).isEqualTo(1);

        assertThat(jdbc.queryForList("""
                SELECT relname FROM pg_class JOIN pg_namespace ON pg_namespace.oid = relnamespace
                WHERE nspname = 'client_management' AND relname LIKE '%outreach_snapshot%'
                """, String.class)).isEmpty();
        assertThat(configuration.load().validateWithResult().validationSuccessful).isTrue();
    }

    // A session lock, as the service and the migration image use: V27 builds an index concurrently.
    private static FluentConfiguration flyway(DataSource source) {
        return Flyway.configure().dataSource(source).defaultSchema("client_management")
                .schemas("client_management").locations("classpath:db/migration/client-management")
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
    }

    private static UUID export(JdbcTemplate jdbc, String age) {
        UUID snapshot = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO client_management.outreach_snapshot_receipt (snapshot_id, legal_entity_id, caller_id,
                    idempotency_key, schema_version, captured_at, expires_at, total_clients)
                VALUES (?, 'SG-TEST-ENTITY', 'outreach-machine', ?, 1, now() - CAST(? AS interval),
                    now() - CAST(? AS interval) + interval '24 hours', 2)
                """, snapshot, UUID.randomUUID(), age, age);
        for (int i = 0; i < 2; i++) {
            jdbc.update("""
                    INSERT INTO client_management.outreach_snapshot_client (snapshot_id, client_id, page_cursor, payload)
                    VALUES (?, ?, ?, '{"firstName":"Synthetic"}'::jsonb)
                    """, snapshot, UUID.randomUUID(), UUID.randomUUID());
        }
        return snapshot;
    }
}
