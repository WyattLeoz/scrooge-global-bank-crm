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
 * V31 and V32 are additive: runs, rejections and import audits written at V30 survive unchanged, the
 * previous release's insert and complete statements (the columns its entities map, and nothing
 * else) still work afterwards, the widened checks accept the file importer's values, and the new
 * checks refuse what they should. The lookup index is built concurrently and left valid.
 */
@Testcontainers(disabledWithoutDocker = true)
class BankFileMigrationCompatibilityIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    @Test
    void theFileColumnsArriveWithoutBreakingThePreviousRelease() throws Exception {
        var database = ScratchDatabase.create("bank_file_upgrade");
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        // A session lock, as the service and the migration image use: V27 and V32 build indexes
        // concurrently, which would wait forever on the transaction Flyway's default lock keeps open.
        FluentConfiguration configuration = Flyway.configure().dataSource(source).defaultSchema("client_management")
            .schemas("client_management").locations("classpath:db/migration/client-management")
            .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
        configuration.target("30").load().migrate();
        // Each statement takes a new connection, so the schema is set on the URL.
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.url() + "?currentSchema=client_management",
            database.username(), database.password()));

        Instant started = Instant.parse("2026-10-30T01:00:00Z");
        UUID succeeded = previousReleaseInsertsRun(jdbc, started);
        previousReleaseCompletesRun(jdbc, succeeded, "SUCCEEDED", null, null, null);
        UUID failed = previousReleaseInsertsRun(jdbc, started);
        previousReleaseCompletesRun(jdbc, failed, "FAILED", "FETCH", "UNAVAILABLE", 0);
        UUID rejection = previousReleaseInsertsRejection(jdbc, failed, started);
        UUID audit = previousReleaseInsertsAudit(jdbc, failed, "PARTIALLY_SUCCESSFUL", started);

        configuration.target("latest").load().migrate();

        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM flyway_schema_history WHERE version IS NOT NULL",
            Integer.class)).isGreaterThanOrEqualTo(32);
        Map<String, Object> kept = jdbc.queryForMap("SELECT * FROM import_run WHERE run_id = ?", failed);
        assertThat(kept)
            .containsEntry("status", "FAILED")
            .containsEntry("failure_stage", "FETCH")
            .containsEntry("failure_category", "UNAVAILABLE")
            .containsEntry("failed_page_index", 0)
            .containsEntry("file_name", null)
            .containsEntry("file_sha256", null)
            .containsEntry("failed_line_number", null);
        assertThat(jdbc.queryForMap("SELECT line_number, field_name FROM import_rejection WHERE rejection_id = ?",
            rejection)).containsEntry("line_number", null).containsEntry("field_name", null);
        assertThat(jdbc.queryForObject("SELECT outcome FROM import_audit_outbox WHERE event_id = ?", String.class,
            audit)).isEqualTo("PARTIALLY_SUCCESSFUL");

        // The previous release keeps working after the upgrade.
        UUID afterUpgrade = previousReleaseInsertsRun(jdbc, started.plusSeconds(60));
        previousReleaseCompletesRun(jdbc, afterUpgrade, "PARTIALLY_SUCCESSFUL", "SAVE", "INTERNAL_FAILURE", 3);
        previousReleaseInsertsRejection(jdbc, afterUpgrade, started.plusSeconds(61));
        previousReleaseInsertsAudit(jdbc, afterUpgrade, "FAILED", started.plusSeconds(62));
        assertThat(jdbc.queryForObject("SELECT status FROM import_run WHERE run_id = ?", String.class, afterUpgrade))
            .isEqualTo("PARTIALLY_SUCCESSFUL");

        // The file importer's values are accepted.
        UUID fileRun = previousReleaseInsertsRun(jdbc, started.plusSeconds(120));
        jdbc.update("""
            UPDATE import_run SET status = 'SKIPPED', completed_at = ?, failure_stage = 'VALIDATE',
                failure_category = 'DUPLICATE_FILE', file_name = 'transactions_2026-11-02T0900.csv',
                file_object_key = 'processing/x/transactions_2026-11-02T0900.csv', file_size_bytes = 2048,
                file_sha256 = ?, file_format = 'CSV_V1', expected_record_count = 12, failed_page_index = NULL,
                failed_line_number = NULL
            WHERE run_id = ?""", Timestamp.from(started.plusSeconds(121)), "0f".repeat(32), fileRun);
        jdbc.update("""
            INSERT INTO import_rejection (rejection_id, run_id, source_system, legal_entity_id, source_record_key,
                reason_code, reason_detail, occurred_at, expires_at, line_number, field_name)
            VALUES (?, ?, 'CORE-BANK', ?, NULL, 'MALFORMED_LINE', 'line is not a CSV v1 record', ?, ?, 10, NULL)""",
            UUID.randomUUID(), fileRun, ENTITY, Timestamp.from(started), Timestamp.from(started.plusSeconds(86_400)));
        previousReleaseInsertsAudit(jdbc, fileRun, "SKIPPED", started.plusSeconds(122));

        // And the new checks refuse what they should.
        assertThatThrownBy(() -> jdbc.update("UPDATE import_run SET file_sha256 = 'ABC' WHERE run_id = ?", fileRun))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE import_run SET failed_line_number = 0 WHERE run_id = ?", fileRun))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE import_run SET failure_stage = 'PARSE' WHERE run_id = ?", fileRun))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE import_run SET status = 'IGNORED' WHERE run_id = ?", fileRun))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE import_run SET file_size_bytes = -1 WHERE run_id = ?", fileRun))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE import_rejection SET line_number = 0 WHERE run_id = ?", fileRun))
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.queryForObject("""
            SELECT i.indisvalid FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid
            WHERE c.relname = 'ix_import_run_file'""", Boolean.class)).isTrue();
    }

    /** The columns the previous release's {@code ImportRun} maps, as Hibernate inserts them. */
    private static UUID previousReleaseInsertsRun(JdbcTemplate jdbc, Instant startedAt) {
        UUID runId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO import_run (run_id, source_system, legal_entity_id, cursor_before, cursor_after, started_at,
                completed_at, status, processed_count, accepted_count, rejected_count, expires_at, failure_stage,
                failure_category, failure_detail, failed_page_index)
            VALUES (?, 'CORE-BANK', ?, NULL, NULL, ?, NULL, 'RUNNING', 0, 0, 0, ?, NULL, NULL, NULL, NULL)""",
            runId, ENTITY, Timestamp.from(startedAt), Timestamp.from(startedAt.plusSeconds(30L * 86_400)));
        return runId;
    }

    private static void previousReleaseCompletesRun(JdbcTemplate jdbc, UUID runId, String status, String stage,
        String category, Integer pageIndex) {
        jdbc.update("""
            UPDATE import_run SET cursor_after = 'cursor-1', completed_at = started_at + interval '5 seconds',
                status = ?, processed_count = 4, accepted_count = 2, rejected_count = 2, failure_stage = ?,
                failure_category = ?, failure_detail = ?, failed_page_index = ?
            WHERE run_id = ?""", status, stage, category, stage == null ? null : "detail", pageIndex, runId);
    }

    private static UUID previousReleaseInsertsRejection(JdbcTemplate jdbc, UUID runId, Instant at) {
        UUID rejectionId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO import_rejection (rejection_id, run_id, source_system, legal_entity_id, source_record_key,
                reason_code, reason_detail, redacted_payload, occurred_at, expires_at)
            VALUES (?, ?, 'CORE-BANK', ?, 'SIM-1-1', 'INVALID_MONEY', 'record value is not a positive number', NULL,
                ?, ?)""", rejectionId, runId, ENTITY, Timestamp.from(at), Timestamp.from(at.plusSeconds(30L * 86_400)));
        return rejectionId;
    }

    private static UUID previousReleaseInsertsAudit(JdbcTemplate jdbc, UUID runId, String outcome, Instant at) {
        UUID eventId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO import_audit_outbox (event_id, operation_id, correlation_id, actor_id, run_id, action, outcome,
                reason_category, occurred_at, sanitized_payload)
            VALUES (?, ?, ?, 'SYSTEM', ?, 'TRANSACTION_IMPORT_COMPLETED', ?, NULL, ?, '{"processedCount": 4}'::jsonb)""",
            eventId, "import-run:" + runId + ":completed:" + eventId, "import:" + runId, runId, outcome,
            Timestamp.from(at));
        return eventId;
    }
}
