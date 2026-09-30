package com.scrooge.crm.meetingcopilot.integration;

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
 * Verifies the Phase 2 schema against real PostgreSQL.
 *
 * <p>Deliberately not H2, for the same reason as user-management's own
 * SchemaMigrationIT: the dedupe unique index and several CHECK constraints
 * depend on PostgreSQL behaviour an in-memory substitute would not reproduce.
 *
 * <p>Runs Flyway directly rather than through a Spring context, so it tests
 * the migrations themselves, independent of the application's own wiring.
 */
@Testcontainers(disabledWithoutDocker = true)
class SchemaMigrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static DataSource dataSource;

    @BeforeAll
    static void migrate() {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());
        dataSource = ds;

        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
    }

    @Test
    void migrationCreatesExactlyNineServiceOwnedTables() throws SQLException {
        assertThat(tableExists("meeting")).isTrue();
        assertThat(tableExists("meeting_context_snapshot")).isTrue();
        assertThat(tableExists("context_item")).isTrue();
        assertThat(tableExists("generated_document")).isTrue();
        assertThat(tableExists("source_reference")).isTrue();
        assertThat(tableExists("copilot_event")).isTrue();
        assertThat(tableExists("meeting_conversation")).isTrue();
        assertThat(tableExists("conversation_message")).isTrue();
        assertThat(tableExists("message_context_citation")).isTrue();
        assertThat(serviceTableCount()).isEqualTo(9);
    }

    @Test
    void aMeetingsScheduledEndMustBeAfterItsStart() throws SQLException {
        assertThatThrownBy(() -> execute("insert into meeting "
                + "(id, agent_id, client_id, title, scheduled_start, scheduled_end, origin) values ('"
                + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', '" + UUID.randomUUID()
                + "', 'Bad window', '2026-10-01T10:00:00Z', '2026-10-01T09:00:00Z', 'CRM')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_meeting_window");
    }

    @Test
    void aMeetingsOriginMustBeAKnownValue() throws SQLException {
        assertThatThrownBy(() -> execute("insert into meeting "
                + "(id, agent_id, client_id, title, scheduled_start, scheduled_end, origin) values ('"
                + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', '" + UUID.randomUUID()
                + "', 'Bad origin', now(), now() + interval '1 hour', 'EMAIL')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_meeting_origin");
    }

    @Test
    void twoContextItemsWithTheSameContentHashCannotEnterOneSnapshot() throws SQLException {
        UUID meetingId = insertMeeting();
        UUID snapshotId = insertSnapshot(meetingId);
        insertContextItem(snapshotId, "hash-a", 0);

        assertThatThrownBy(() -> insertContextItem(snapshotId, "hash-a", 1))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_context_item_snapshot_content_hash");

        // A different snapshot may reuse the same hash - the constraint is scoped per snapshot.
        UUID otherSnapshotId = insertSnapshot(meetingId);
        insertContextItem(otherSnapshotId, "hash-a", 0);
    }

    @Test
    void aContextItemsSourceKindMustBeAKnownValue() throws SQLException {
        UUID meetingId = insertMeeting();
        UUID snapshotId = insertSnapshot(meetingId);

        assertThatThrownBy(() -> execute("insert into context_item "
                + "(id, snapshot_id, source_kind, source_ref, occurred_at, content, content_hash, ordinal) values ('"
                + UUID.randomUUID() + "', '" + snapshotId + "', 'SMS_MESSAGE', 'ref', now(), 'content', 'hash', 0)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_context_item_source_kind");
    }

    @Test
    void aGeneratedDocumentsKindAndStatusMustBeKnownValues() throws SQLException {
        UUID meetingId = insertMeeting();

        assertThatThrownBy(() -> insertDocumentWith(meetingId, "kind", "'INVOICE'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_generated_document_kind");
        assertThatThrownBy(() -> insertDocumentWith(meetingId, "status", "'SENT'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_generated_document_status");
    }

    @Test
    void aGeneratedDocumentsVersionMustBeAtLeastOne() throws SQLException {
        UUID meetingId = insertMeeting();
        assertThatThrownBy(() -> insertDocumentWith(meetingId, "version", "0"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_generated_document_version");
    }

    @Test
    void aSourceReferenceMustPointAtAnExistingDocumentAndContextItem() throws SQLException {
        assertThatThrownBy(() -> execute("insert into source_reference "
                + "(id, document_id, context_item_id, source_kind, source_ref, occurred_at) values ('"
                + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', '" + UUID.randomUUID()
                + "', 'CRM_NOTE', 'ref', now())"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("fk_source_reference_document");
    }

    @Test
    void aCopilotEventsOutcomeMustBeAKnownValue() throws SQLException {
        UUID meetingId = insertMeeting();
        assertThatThrownBy(() -> execute("insert into copilot_event "
                + "(id, meeting_id, client_id, action, outcome, occurred_at, correlation_id) values ('"
                + UUID.randomUUID() + "', '" + meetingId + "', '" + UUID.randomUUID()
                + "', 'PACK_GENERATED', 'MAYBE', now(), 'corr-1')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_copilot_event_outcome");
    }

    @Test
    void anyCopilotEventActionIsAcceptedBecauseThatVocabularyStillGrows() throws SQLException {
        UUID meetingId = insertMeeting();
        execute("insert into copilot_event "
                + "(id, meeting_id, client_id, action, outcome, occurred_at, correlation_id) values ('"
                + UUID.randomUUID() + "', '" + meetingId + "', '" + UUID.randomUUID()
                + "', 'SOME_FUTURE_ACTION', 'SUCCEEDED', now(), 'corr-2')");
    }

    @Test
    void aMeetingCanHaveOnlyOneConversation() throws SQLException {
        UUID meetingId = insertMeeting();
        insertConversation(meetingId);

        assertThatThrownBy(() -> insertConversation(meetingId))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_meeting_conversation_meeting");
    }

    @Test
    void aConversationMessagesRoleMustBeAKnownValue() throws SQLException {
        UUID conversationId = insertConversation(insertMeeting());

        assertThatThrownBy(() -> execute("insert into conversation_message "
                + "(id, conversation_id, role, content, ordinal) values ('"
                + UUID.randomUUID() + "', '" + conversationId + "', 'SYSTEM', 'content', 0)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_conversation_message_role");
    }

    @Test
    void twoConversationMessagesCannotShareAnOrdinal() throws SQLException {
        UUID conversationId = insertConversation(insertMeeting());
        execute("insert into conversation_message "
                + "(id, conversation_id, role, content, ordinal) values ('"
                + UUID.randomUUID() + "', '" + conversationId + "', 'AGENT', 'hi', 0)");

        assertThatThrownBy(() -> execute("insert into conversation_message "
                + "(id, conversation_id, role, content, ordinal) values ('"
                + UUID.randomUUID() + "', '" + conversationId + "', 'ASSISTANT', 'reply', 0)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_conversation_message_conversation_ordinal");
    }

    private static boolean tableExists(String name) throws SQLException {
        try (Connection c = dataSource.getConnection();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(
                        "select to_regclass('public." + name + "') is not null as present")) {
            return rs.next() && rs.getBoolean("present");
        }
    }

    private static int serviceTableCount() throws SQLException {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "select count(*) from information_schema.tables where table_schema = 'public' and table_type = 'BASE TABLE' and table_name <> 'flyway_schema_history'")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private static void execute(String sql) throws SQLException {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.executeUpdate(sql);
        }
    }

    private static UUID insertMeeting() throws SQLException {
        UUID id = UUID.randomUUID();
        execute("insert into meeting (id, agent_id, client_id, title, scheduled_start, scheduled_end, origin) values ('"
                + id + "', '" + UUID.randomUUID() + "', '" + UUID.randomUUID()
                + "', 'Quarterly review', now(), now() + interval '1 hour', 'CRM')");
        return id;
    }

    private static UUID insertSnapshot(UUID meetingId) throws SQLException {
        UUID id = UUID.randomUUID();
        execute("insert into meeting_context_snapshot (id, meeting_id, built_at, item_count, budget_used) values ('"
                + id + "', '" + meetingId + "', now(), 0, 0)");
        return id;
    }

    private static void insertContextItem(UUID snapshotId, String contentHash, int ordinal) throws SQLException {
        execute("insert into context_item "
                + "(id, snapshot_id, source_kind, source_ref, occurred_at, content, content_hash, ordinal) values ('"
                + UUID.randomUUID() + "', '" + snapshotId + "', 'CRM_NOTE', 'note-1', now(), 'content', '"
                + contentHash + "', " + ordinal + ")");
    }

    private static UUID insertConversation(UUID meetingId) throws SQLException {
        UUID id = UUID.randomUUID();
        execute("insert into meeting_conversation (id, meeting_id, last_message_at) values ('"
                + id + "', '" + meetingId + "', now())");
        return id;
    }

    /** Inserts an otherwise valid generated_document with one column overridden, to probe a single constraint. */
    private static void insertDocumentWith(UUID meetingId, String extraColumn, String extraValue) throws SQLException {
        String kind = "kind".equals(extraColumn) ? extraValue : "'MEETING_BRIEF'";
        String status = "status".equals(extraColumn) ? extraValue : "'READY_FOR_REVIEW'";
        String version = "version".equals(extraColumn) ? extraValue : "1";
        execute("insert into generated_document (id, meeting_id, pack_id, kind, status, version, body) values ('"
                + UUID.randomUUID() + "', '" + meetingId + "', '" + UUID.randomUUID() + "', " + kind + ", " + status
                + ", " + version + ", 'body')");
    }
}
