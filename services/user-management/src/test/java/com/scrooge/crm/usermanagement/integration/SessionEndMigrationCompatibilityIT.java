package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * V14 and V15 are additive: sessions and audit rows written at V13 survive, the backfill marks
 * only sessions that were already over, the previous release's session and outbox statements
 * (the columns its entities map, and nothing else) still work afterwards, and the partial index is
 * built concurrently and left valid.
 */
@Testcontainers(disabledWithoutDocker = true)
class SessionEndMigrationCompatibilityIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final String SCHEMA = "user_management";

    @Test
    void sessionEndRecordingArrivesWithoutBreakingThePreviousRelease() throws SQLException {
        // A session lock, as the service and the migration image use: V15 builds its index
        // concurrently, which would wait forever on the transaction Flyway's default lock keeps open.
        FluentConfiguration configuration = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration/user-management").defaultSchema(SCHEMA).schemas(SCHEMA)
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
        configuration.target("13").load().migrate();

        Instant now = Instant.now();
        try (Connection db = connect()) {
            UUID user = previousReleaseInsertsUser(db);
            UUID live = previousReleaseInsertsSession(db, user, now.minus(Duration.ofHours(1)), now.minusSeconds(60));
            UUID idle = previousReleaseInsertsSession(db, user, now.minus(Duration.ofHours(2)),
                    now.minus(Duration.ofMinutes(45)));
            UUID tooLong = previousReleaseInsertsSession(db, user, now.minus(Duration.ofHours(9)),
                    now.minus(Duration.ofMinutes(5)));
            UUID loggedOut = previousReleaseInsertsSession(db, user, now.minus(Duration.ofHours(1)), now.minusSeconds(60));
            previousReleaseTerminates(db, loggedOut);
            UUID audit = previousReleaseInsertsAudit(db, user);

            configuration.target("latest").load().migrate();

            assertThat(endRecorded(db, live)).isFalse();
            assertThat(endRecorded(db, idle)).isTrue();
            assertThat(endRecorded(db, tooLong)).isTrue();
            assertThat(endRecorded(db, loggedOut)).isTrue();
            assertThat(single(db, "SELECT reason_code FROM audit_outbox WHERE event_id = '" + audit + "'")).isNull();
            assertThat(single(db, "SELECT status FROM crm_session WHERE id = '" + loggedOut + "'"))
                    .isEqualTo("TERMINATED");

            // The previous release keeps working after the upgrade: it inserts, finds, extends and
            // terminates sessions, and appends audit rows, through the columns it maps.
            UUID afterUpgrade = previousReleaseInsertsSession(db, user, now.minusSeconds(30), now.minusSeconds(30));
            assertThat(single(db, """
                    SELECT s.status FROM crm_session s JOIN crm_user u ON u.id = s.user_id
                    WHERE s.origin_jti = 'family-%s'""".formatted(afterUpgrade))).isEqualTo("ACTIVE");
            try (PreparedStatement extend = db.prepareStatement(
                    "UPDATE crm_session SET last_activity_at = ? WHERE id = ? AND status = 'ACTIVE'")) {
                extend.setTimestamp(1, Timestamp.from(now));
                extend.setObject(2, afterUpgrade);
                assertThat(extend.executeUpdate()).isEqualTo(1);
            }
            previousReleaseTerminates(db, afterUpgrade);
            previousReleaseInsertsAudit(db, user);
            assertThat(single(db, "SELECT page_hidden_at FROM crm_session WHERE id = '" + afterUpgrade + "'"))
                    .isNull();

            assertThat(single(db, """
                    SELECT i.indisvalid::text FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid
                    WHERE c.relname = 'ix_crm_session_end_unrecorded'""")).isEqualTo("true");
        }
    }

    private static Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET search_path TO " + SCHEMA);
        }
        return connection;
    }

    private static UUID previousReleaseInsertsUser(Connection db) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Statement statement = db.createStatement()) {
            statement.execute("""
                    INSERT INTO crm_user (id, first_name, last_name, email, email_normalized, role, status)
                    VALUES ('%s', 'Ada', 'Lovelace', 'ada@bank.test', 'ada@bank.test', 'AGENT', 'ACTIVE')
                    """.formatted(id));
        }
        return id;
    }

    /** The columns the previous release's {@code CrmSession} maps, as Hibernate inserts them. */
    private static UUID previousReleaseInsertsSession(Connection db, UUID user, Instant authenticatedAt,
            Instant lastActivityAt) throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement insert = db.prepareStatement("""
                INSERT INTO crm_session (id, user_id, origin_jti, cognito_sub, authenticated_at, last_activity_at,
                    status, terminated_at, termination_reason, created_at)
                VALUES (?, ?, ?, 'subject', ?, ?, 'ACTIVE', NULL, NULL, ?)""")) {
            insert.setObject(1, id);
            insert.setObject(2, user);
            insert.setString(3, "family-" + id);
            insert.setTimestamp(4, Timestamp.from(authenticatedAt));
            insert.setTimestamp(5, Timestamp.from(lastActivityAt));
            insert.setTimestamp(6, Timestamp.from(authenticatedAt));
            insert.executeUpdate();
        }
        return id;
    }

    private static void previousReleaseTerminates(Connection db, UUID session) throws SQLException {
        try (Statement statement = db.createStatement()) {
            statement.execute("""
                    UPDATE crm_session SET status = 'TERMINATED', terminated_at = now(), termination_reason = 'LOGOUT'
                    WHERE id = '%s'""".formatted(session));
        }
    }

    /** The columns the previous release's {@code AuditOutbox} maps. */
    private static UUID previousReleaseInsertsAudit(Connection db, UUID user) throws SQLException {
        UUID eventId = UUID.randomUUID();
        try (Statement statement = db.createStatement()) {
            statement.execute("""
                    INSERT INTO audit_outbox (id, event_id, idempotency_key, actor_user_id, target_user_id, action,
                        outcome, occurred_at, correlation_id, payload, status, attempt_count, next_attempt_at,
                        created_at, redrive_count, content_digest)
                    VALUES ('%s', '%s', 'LOGOUT_SUCCEEDED:%s', '%s', '%s', 'LOGOUT_SUCCEEDED', 'SUCCEEDED', now(),
                        'correlation', '{}'::jsonb, 'PENDING', 0, now(), now(), 0, '%s')
                    """.formatted(UUID.randomUUID(), eventId, eventId, user, user, "0".repeat(64)));
        }
        return eventId;
    }

    private static boolean endRecorded(Connection db, UUID session) throws SQLException {
        return single(db, "SELECT end_recorded_at FROM crm_session WHERE id = '" + session + "'") != null;
    }

    private static String single(Connection db, String query) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet rows = statement.executeQuery(query)) {
            assertThat(rows.next()).as(query).isTrue();
            return rows.getString(1);
        }
    }
}
