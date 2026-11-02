package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Verifies the schema against real PostgreSQL.
 *
 * <p>Deliberately not H2. Two of this schema's most important guarantees — the
 * single-root partial unique index and case-insensitive email reservation that
 * survives deletion — depend on PostgreSQL behaviour that an in-memory
 * substitute will not reproduce. Testing them anywhere else would prove nothing.
 *
 * <p>Runs Flyway directly rather than through a Spring context, so it tests the
 * migration itself without needing a reachable identity provider.
 */
@Testcontainers(disabledWithoutDocker = true)
class SchemaMigrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    /** The service's own schema, matching spring.flyway.default-schema. */
    private static final String SCHEMA = "user_management";

    static DataSource dataSource;

    /**
     * A session lock, as the service and the migration image use: V15 builds an index concurrently,
     * which would wait forever on the transaction Flyway's default lock keeps open.
     */
    private static final java.util.Map<String, String> SESSION_LOCK =
            java.util.Map.of("flyway.postgresql.transactional.lock", "false");

    @BeforeAll
    static void migrate() {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setCurrentSchema(SCHEMA);
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());
        dataSource = ds;

        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration/user-management")
                .defaultSchema(SCHEMA).schemas(SCHEMA).configuration(SESSION_LOCK).load().migrate();
    }

    @Test
    void mainSchemaUpgradesWithoutReplacingItsRootAdminMigration() {
        String upgradeSchema = "main_upgrade";
        Flyway main = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration/user-management")
                .defaultSchema(upgradeSchema).schemas(upgradeSchema).configuration(SESSION_LOCK).target("11").load();
        main.migrate();
        assertThat(main.info().current().getDescription()).isEqualTo("allow multiple root admins");

        Flyway upgraded = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration/user-management")
                .defaultSchema(upgradeSchema).schemas(upgradeSchema).configuration(SESSION_LOCK).load();
        assertThat(upgraded.migrate().migrationsExecuted).isEqualTo(4);
        upgraded.validate();
        assertThat(upgraded.info().current().getDescription()).isEqualTo("session end recording index");
        assertThat(upgraded.migrate().migrationsExecuted).isZero();
    }

    @Test
    void migrationCreatesExactlyEightServiceOwnedTables() throws SQLException {
        assertThat(tableExists("crm_user")).isTrue();
        assertThat(tableExists("crm_session")).isTrue();
        assertThat(tableExists("crm_email_reservation")).isTrue();
        assertThat(tableExists("audit_outbox")).isTrue();
        assertThat(tableExists("identity_command_outbox")).isTrue();
        assertThat(tableExists("email_change_request")).isTrue();
        assertThat(tableExists("promotion_transition")).isTrue();
        assertThat(tableExists("notification_outbox")).isTrue();
        assertThat(serviceTableCount()).isEqualTo(8);
    }

    @Test
    void v2AddsSessionBindingAndCredentialTransitionColumns() throws SQLException {
        assertThat(columnExists("crm_session", "origin_jti")).isTrue();
        assertThat(columnExists("crm_session", "cognito_sub")).isTrue();
        assertThat(columnExists("crm_user", "onboarding_completed_at")).isTrue();
        assertThat(columnExists("crm_user", "credential_transition_id")).isTrue();
    }

    @Test
    void v14AddsSessionEndColumnsAndTheAuditReasonCodeAndV15ItsPartialIndex() throws SQLException {
        assertThat(columnExists("crm_session", "page_hidden_at")).isTrue();
        assertThat(columnExists("crm_session", "end_recorded_at")).isTrue();
        assertThat(columnExists("audit_outbox", "reason_code")).isTrue();
        assertThat(indexExists("ix_crm_session_end_unrecorded")).isTrue();
    }

    @Test
    void v3AddsDispatchBookkeepingColumnsAndItsStaleClaimIndex() throws SQLException {
        assertThat(columnExists("audit_outbox", "claimed_at")).isTrue();
        assertThat(columnExists("audit_outbox", "claimed_by")).isTrue();
        assertThat(columnExists("audit_outbox", "last_error")).isTrue();
        assertThat(columnExists("audit_outbox", "failed_at")).isTrue();
        assertThat(columnExists("audit_outbox", "redrive_count")).isTrue();
        assertThat(columnExists("audit_outbox", "content_digest")).isTrue();

        // V2's ix_audit_outbox_dispatch is partial on PENDING and FAILED, so a scan
        // for a dead dispatcher's CLAIMED rows needs its own index.
        assertThat(indexExists("ix_audit_outbox_stale_claim")).isTrue();
    }

    @Test
    void v5AddsIdentityDispatchBookkeepingColumnsAndIndexes() throws SQLException {
        assertThat(columnExists("identity_command_outbox", "claimed_at")).isTrue();
        assertThat(columnExists("identity_command_outbox", "claimed_by")).isTrue();
        assertThat(columnExists("identity_command_outbox", "last_error")).isTrue();
        assertThat(columnExists("identity_command_outbox", "failed_at")).isTrue();
        assertThat(columnExists("identity_command_outbox", "user_sequence")).isTrue();
        assertThat(columnExists("crm_user", "identity_command_sequence")).isTrue();

        assertThat(indexExists("ix_identity_command_outbox_stale_claim")).isTrue();
        // The unique index on (user_id, user_sequence) serves the per-user ordering predicate.
        assertThat(indexExists("uq_identity_command_outbox_user_sequence")).isTrue();
    }

    @Test
    void v6AddsEmailReservationAndNotificationDeliveryColumns() throws SQLException {
        assertThat(columnExists("crm_email_reservation", "pending_request_id")).isTrue();
        assertThat(columnExists("email_change_request", "failed_attempts")).isTrue();
        assertThat(columnExists("email_change_request", "previous_email")).isTrue();
        assertThat(indexExists("ix_notification_outbox_dispatch")).isTrue();
        assertThat(indexExists("ix_notification_outbox_stale_claim")).isTrue();
    }

    @Test
    void aUsersCommandSequenceCannotRepeatOrStartBelowOne() throws SQLException {
        UUID user = UUID.randomUUID();
        insertUserRaw(user, "identity-sequence@bank.com", "AGENT", "PENDING", null);
        insertIdentityCommand(user, "sequence-first", 1);

        // Two commands in one place of a user's commit order would make their order undefined.
        assertThatThrownBy(() -> insertIdentityCommand(user, "sequence-repeated", 1))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_identity_command_outbox_user_sequence");
        assertThatThrownBy(() -> insertIdentityCommand(user, "sequence-zero", 0))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_identity_command_outbox_user_sequence");
        assertThatThrownBy(() -> execute("update crm_user set identity_command_sequence = -1 where id = '" + user + "'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_crm_user_identity_command_sequence");
    }

    @Test
    void identityCommandBookkeepingMustAgreeWithItsStatus() throws SQLException {
        UUID user = UUID.randomUUID();
        insertUserRaw(user, "identity-state@bank.com", "AGENT", "PENDING", null);

        assertThatThrownBy(() -> insertIdentityCommandWith(user, "claim-missing", "status", "'CLAIMED'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_identity_command_outbox_claim_consistent");
        assertThatThrownBy(() -> insertIdentityCommandWith(user, "claim-half", "claimed_by", "'dispatcher'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_identity_command_outbox_claim_consistent");
        assertThatThrownBy(() -> insertIdentityCommandWith(user, "completed-no-timestamp", "status", "'COMPLETED'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_identity_command_outbox_completed_consistent");
        assertThatThrownBy(() -> insertIdentityCommandWith(user, "failed-no-timestamp", "status", "'FAILED'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_identity_command_outbox_failed_consistent");

        // Any command type is accepted: UM-016 and UM-018 still add types.
        insertIdentityCommandWith(user, "future-type", "command_type", "'SOME_FUTURE_COMMAND'");
    }

    @Test
    void anUnknownAuditOutcomeIsRejectedWhileTheClosedVocabularyIsAccepted() throws SQLException {
        assertThatThrownBy(() -> insertAuditOutbox("outcome-unknown", "USER_CREATED", "MAYBE"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_audit_outbox_outcome");

        insertAuditOutbox("outcome-succeeded", "USER_CREATED", "SUCCEEDED");
        insertAuditOutbox("outcome-denied", "USER_DISABLED", "DENIED");
        insertAuditOutbox("outcome-failed", "USER_DISABLED", "FAILED");
    }

    @Test
    void anyAuditActionIsAcceptedBecauseThatVocabularyStillGrows() throws SQLException {
        // Deliberately no ck_audit_outbox_action: every workflow from UM-008 onwards
        // adds event types, and a constraint would force a migration for each one.
        insertAuditOutbox("action-future", "SOME_FUTURE_ACTION", "SUCCEEDED");
    }

    @Test
    void aDuplicateAuditEventIdIsRejected() throws SQLException {
        UUID eventId = UUID.randomUUID();
        execute("insert into audit_outbox (id, event_id, idempotency_key, action, outcome, occurred_at, correlation_id) values ('"
                + UUID.randomUUID() + "', '" + eventId
                + "', 'duplicate-event-a', 'USER_CREATED', 'SUCCEEDED', now(), 'correlation')");

        // The event ID is the final store's idempotency key, so the journal must not be
        // able to hold two rows claiming to be the same event.
        assertThatThrownBy(() -> execute(
                "insert into audit_outbox (id, event_id, idempotency_key, action, outcome, occurred_at, correlation_id) values ('"
                        + UUID.randomUUID() + "', '" + eventId
                        + "', 'duplicate-event-b', 'USER_CREATED', 'SUCCEEDED', now(), 'correlation')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_audit_outbox_event_id");
    }

    @Test
    void aClaimedRecordMustRecordWhoClaimedItAndWhen() throws SQLException {
        // Without this, a crashed dispatcher's rows would be indistinguishable from
        // live ones and would never be reclaimed.
        // CLAIMED with neither claim column set.
        assertThatThrownBy(() -> insertAuditOutboxWith("claim-missing", "status", "'CLAIMED'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_audit_outbox_claim_consistent");

        // claimed_at without claimed_by: the pair must not drift apart.
        assertThatThrownBy(() -> insertAuditOutboxWith("claim-half", "claimed_at", "now()"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_audit_outbox_claim_consistent");
    }

    @Test
    void terminalTimestampsMustMatchTerminalStatus() throws SQLException {
        assertThatThrownBy(() -> insertAuditOutboxWith("delivered-no-status", "delivered_at", "now()"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_audit_outbox_delivered_consistent");

        assertThatThrownBy(() -> insertAuditOutboxWith("failed-no-timestamp", "status", "'FAILED'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_audit_outbox_failed_consistent");

        assertThatThrownBy(() -> insertAuditOutboxWith("negative-redrive", "redrive_count", "-1"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_audit_outbox_redrive_count");
    }

    @Test
    void duplicateOriginJtiIsRejectedWhenBound() throws SQLException {
        UUID user = UUID.randomUUID();
        insertUserRaw(user, "session-owner@bank.com", "AGENT", "ACTIVE", null);
        execute("insert into crm_session (id, user_id, authenticated_at, last_activity_at, status, origin_jti, cognito_sub) values ('"
                + UUID.randomUUID() + "', '" + user + "', now(), now(), 'ACTIVE', 'family', 'subject')");
        assertThatThrownBy(() -> execute("insert into crm_session (id, user_id, authenticated_at, last_activity_at, status, origin_jti, cognito_sub) values ('"
                + UUID.randomUUID() + "', '" + user + "', now(), now(), 'ACTIVE', 'family', 'subject')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_crm_session_origin_jti");
    }

    @Test
    void onlyOnePendingEmailChangeIsAllowedForEachUserAndProposedEmail() throws SQLException {
        UUID firstUser = UUID.randomUUID();
        UUID secondUser = UUID.randomUUID();
        insertUserRaw(firstUser, "email-first@bank.com", "AGENT", "ACTIVE", null);
        insertUserRaw(secondUser, "email-second@bank.com", "AGENT", "ACTIVE", null);
        insertEmailChange(UUID.randomUUID(), firstUser, firstUser, "pending@bank.com");

        assertThatThrownBy(() -> insertEmailChange(UUID.randomUUID(), firstUser, firstUser, "other@bank.com"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_email_change_request_pending_user");
        assertThatThrownBy(() -> insertEmailChange(UUID.randomUUID(), secondUser, secondUser, "pending@bank.com"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_email_change_request_pending_email");
    }

    @Test
    void outboxAndPromotionIdempotencyKeysAreUnique() throws SQLException {
        UUID user = UUID.randomUUID();
        insertUserRaw(user, "outbox-owner@bank.com", "AGENT", "ACTIVE", null);
        execute("insert into audit_outbox (id, event_id, idempotency_key, action, outcome, occurred_at, correlation_id) values ('"
                + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', 'audit-key', 'USER_CREATED', 'SUCCEEDED', now(), 'correlation')");
        assertThatThrownBy(() -> execute("insert into audit_outbox (id, event_id, idempotency_key, action, outcome, occurred_at, correlation_id) values ('"
                + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', 'audit-key', 'USER_CREATED', 'SUCCEEDED', now(), 'correlation')"))
                .isInstanceOf(SQLException.class).hasMessageContaining("uq_audit_outbox_idempotency_key");
        execute("insert into identity_command_outbox (id, idempotency_key, user_id, command_type, user_sequence) values ('"
                + UUID.randomUUID() + "', 'identity-key', '" + user + "', 'CREATE_USER', 1)");
        assertThatThrownBy(() -> execute("insert into identity_command_outbox (id, idempotency_key, user_id, command_type, user_sequence) values ('"
                + UUID.randomUUID() + "', 'identity-key', '" + user + "', 'CREATE_USER', 2)"))
                .isInstanceOf(SQLException.class).hasMessageContaining("uq_identity_command_outbox_idempotency");
        execute("insert into promotion_transition (id, idempotency_key, target_user_id, initiated_by_user_id) values ('"
                + UUID.randomUUID() + "', 'promotion-key', '" + user + "', '" + user + "')");
        assertThatThrownBy(() -> execute("insert into promotion_transition (id, idempotency_key, target_user_id, initiated_by_user_id) values ('"
                + UUID.randomUUID() + "', 'promotion-key', '" + user + "', '" + user + "')"))
                .isInstanceOf(SQLException.class).hasMessageContaining("uq_promotion_transition_idempotency");
    }

    @Test
    void credentialTransitionFieldsMustBeAllPresentOrAllAbsent() throws SQLException {
        assertThatThrownBy(() -> execute("insert into crm_user (id, first_name, last_name, email, email_normalized, role, status, credential_transition_id) values ('"
                + UUID.randomUUID() + "', 'Bad', 'Transition', 'bad-transition@bank.com', 'bad-transition@bank.com', 'AGENT', 'ACTIVE', '"
                + UUID.randomUUID() + "')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_crm_user_credential_transition_consistent");
    }

    @Test
    void severalRootAdminsAreAllowedButNotOnTheSameEmail() throws SQLException {
        insertUser("root-first@bank.com", "ROOT_ADMIN", "ACTIVE");
        insertUser("root-second@bank.com", "ROOT_ADMIN", "ACTIVE");

        // V11 removed the one-root index; email uniqueness still stops a duplicate root.
        assertThatThrownBy(() -> insertUser("root-first@bank.com", "ROOT_ADMIN", "ACTIVE"))
                .isInstanceOf(SQLException.class);
    }

    @Test
    void manyAdminsAndAgentsAreAllowed() throws SQLException {
        insertUser("admin-a@bank.com", "ADMIN", "ACTIVE");
        insertUser("admin-b@bank.com", "ADMIN", "ACTIVE");
        insertUser("agent-a@bank.com", "AGENT", "ACTIVE");

        assertThat(countWhere("role = 'ADMIN'")).isGreaterThanOrEqualTo(2);
    }

    @Test
    void emailIsReservedCaseInsensitively() throws SQLException {
        insertUser("Alice@bank.com", "AGENT", "ACTIVE");

        assertThatThrownBy(() -> insertUser("alice@bank.com", "AGENT", "ACTIVE"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_crm_user_email_normalized");
    }

    @Test
    void aDeletedAccountKeepsItsEmailReserved() throws SQLException {
        insertUser("gone@bank.com", "AGENT", "DELETED");

        // Deletion is soft and the reservation is not filtered on status, so the
        // address can never be handed to a new user.
        assertThatThrownBy(() -> insertUser("gone@bank.com", "AGENT", "ACTIVE"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_crm_user_email_normalized");
    }

    @Test
    void deletedStatusWithoutATimestampIsRejected() {
        assertThatThrownBy(() -> insertUserRaw(UUID.randomUUID(), "bad@bank.com", "AGENT", "DELETED", null))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_crm_user_deleted_consistent");
    }

    @Test
    void anUnknownRoleIsRejected() {
        assertThatThrownBy(() -> insertUser("super@bank.com", "SUPER_ADMIN", "ACTIVE"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_crm_user_role");
    }

    private static boolean tableExists(String name) throws SQLException {
        try (Connection c = dataSource.getConnection();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(
                        "select to_regclass('user_management." + name + "') is not null as present")) {
            return rs.next() && rs.getBoolean("present");
        }
    }

    private static int countWhere(String predicate) throws SQLException {
        try (Connection c = dataSource.getConnection();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("select count(*) from crm_user where " + predicate)) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private static int serviceTableCount() throws SQLException {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "select count(*) from information_schema.tables where table_schema = 'user_management' and table_type = 'BASE TABLE' and table_name <> 'flyway_schema_history'")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private static boolean indexExists(String name) throws SQLException {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "select exists (select 1 from pg_indexes where schemaname = 'user_management' and indexname = '" + name + "')")) {
            return rs.next() && rs.getBoolean(1);
        }
    }

    private static void insertAuditOutbox(String idempotencyKey, String action, String outcome)
            throws SQLException {
        execute("insert into audit_outbox (id, event_id, idempotency_key, action, outcome, occurred_at, correlation_id) values ('"
                + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', '" + idempotencyKey + "', '"
                + action + "', '" + outcome + "', now(), 'correlation')");
    }

    /** Inserts an otherwise valid audit row with one extra column set, to probe a single check constraint. */
    private static void insertAuditOutboxWith(String idempotencyKey, String extraColumn, String extraValue)
            throws SQLException {
        execute("insert into audit_outbox (id, event_id, idempotency_key, action, outcome, occurred_at, correlation_id, "
                + extraColumn + ") values ('" + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', '"
                + idempotencyKey + "', 'USER_CREATED', 'SUCCEEDED', now(), 'correlation', " + extraValue + ")");
    }

    /** Distinct places in a user's command order, so a probe only ever trips the constraint it targets. */
    private static long identityCommandSequence;

    private static void insertIdentityCommand(UUID userId, String idempotencyKey, long userSequence) throws SQLException {
        execute("insert into identity_command_outbox (id, idempotency_key, user_id, command_type, user_sequence) values ('"
                + UUID.randomUUID() + "', '" + idempotencyKey + "', '" + userId + "', 'CREATE_USER', " + userSequence + ")");
    }

    /** Inserts an otherwise valid identity command with one extra column set, to probe a single check constraint. */
    private static void insertIdentityCommandWith(UUID userId, String idempotencyKey, String extraColumn, String extraValue)
            throws SQLException {
        String commandType = "command_type".equals(extraColumn) ? "" : ", command_type";
        String commandTypeValue = "command_type".equals(extraColumn) ? "" : ", 'CREATE_USER'";
        execute("insert into identity_command_outbox (id, idempotency_key, user_id, user_sequence" + commandType + ", "
                + extraColumn + ") values ('" + UUID.randomUUID() + "', '" + idempotencyKey + "', '" + userId + "', "
                + ++identityCommandSequence + commandTypeValue + ", " + extraValue + ")");
    }

    private static boolean columnExists(String table, String column) throws SQLException {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "select exists (select 1 from information_schema.columns where table_schema = 'user_management' and table_name = '" + table + "' and column_name = '" + column + "')")) {
            return rs.next() && rs.getBoolean(1);
        }
    }

    private static void execute(String sql) throws SQLException {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.executeUpdate(sql);
        }
    }

    private static void insertEmailChange(UUID id, UUID userId, UUID actorId, String proposedEmail) throws SQLException {
        execute("insert into email_change_request (id, user_id, initiated_by_user_id, proposed_email, proposed_email_normalized, verification_code_hash, expires_at) values ('"
                + id + "', '" + userId + "', '" + actorId + "', '" + proposedEmail + "', lower('" + proposedEmail
                + "'), 'hash', now() + interval '30 minutes')");
    }

    private static void insertUser(String email, String role, String status) throws SQLException {
        String deletedAt = "DELETED".equals(status) ? "now()" : null;
        insertUserRaw(UUID.randomUUID(), email, role, status, deletedAt);
    }

    private static void insertUserRaw(UUID id, String email, String role, String status, String deletedAtExpr)
            throws SQLException {
        String sql = """
                insert into crm_user
                  (id, first_name, last_name, email, email_normalized, role, status, deleted_at)
                values ('%s', 'Test', 'User', '%s', lower('%s'), '%s', '%s', %s)
                """
                .formatted(id, email, email, role, status, deletedAtExpr == null ? "null" : deletedAtExpr);
        try (Connection c = dataSource.getConnection();
                Statement s = c.createStatement()) {
            s.executeUpdate(sql);
        }
    }
}
