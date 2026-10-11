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
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * V11 on a database that already holds data: a meeting whose one conversation (with messages) and one saved
 * document were written under V10, before a meeting could have several chats. The migration must turn that
 * conversation into the meeting's default chat without moving or losing anything.
 *
 * <p>A fresh Postgres is migrated to V10 first, populated with the old shape, and only then migrated to the latest
 * version - an empty database can never show that a backfill worked.
 */
@Testcontainers(disabledWithoutDocker = true)
class ChatMigrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void aV10ConversationBecomesTheMeetingsDefaultChatWithItsMessagesAndDocumentsIntact() throws SQLException {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());

        Flyway.configure().dataSource(ds).locations("classpath:db/migration").target("10").load().migrate();

        UUID meetingId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        execute(ds, "insert into meeting (id, agent_id, client_id, title, scheduled_start, scheduled_end, origin) values ('"
                + meetingId + "', '" + UUID.randomUUID() + "', '" + UUID.randomUUID()
                + "', 'Quarterly review', now(), now() + interval '1 hour', 'CRM')");
        execute(ds, "insert into meeting_conversation (id, meeting_id, last_message_at) values ('" + conversationId + "', '" + meetingId + "', now())");
        execute(ds, "insert into conversation_message (id, conversation_id, role, content, ordinal) values ('"
                + UUID.randomUUID() + "', '" + conversationId + "', 'AGENT', 'What should I know?', 0)");
        execute(ds, "insert into conversation_message (id, conversation_id, role, content, ordinal) values ('"
                + UUID.randomUUID() + "', '" + conversationId + "', 'ASSISTANT', 'Here is a summary.', 1)");
        execute(ds, "insert into generated_document (id, meeting_id, pack_id, kind, status, version, body) values ('"
                + documentId + "', '" + meetingId + "', '" + UUID.randomUUID() + "', 'MEETING_BRIEF', 'READY_FOR_REVIEW', 1, 'Old brief')");

        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();

        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            ResultSet chat = s.executeQuery("select title, is_default, deleted_at, meeting_id from meeting_conversation where id = '" + conversationId + "'");
            assertThat(chat.next()).as("the conversation row is still there under the same id").isTrue();
            assertThat(chat.getString("title")).isEqualTo("Conversation");
            assertThat(chat.getBoolean("is_default")).as("it is the meeting's default chat").isTrue();
            assertThat(chat.getObject("deleted_at")).isNull();
            assertThat(chat.getObject("meeting_id")).hasToString(meetingId.toString());

            ResultSet messages = s.executeQuery("select count(*) from conversation_message where conversation_id = '" + conversationId + "'");
            assertThat(messages.next()).isTrue();
            assertThat(messages.getInt(1)).as("no message moved or lost").isEqualTo(2);

            ResultSet document = s.executeQuery("select source_chat_id, body from generated_document where id = '" + documentId + "'");
            assertThat(document.next()).isTrue();
            assertThat(document.getObject("source_chat_id")).as("nothing recorded the old document's chat").isNull();
            assertThat(document.getString("body")).isEqualTo("Old brief");
        }

        // After the migration the meeting can gain more chats, but still has exactly one default.
        execute(ds, "insert into meeting_conversation (id, meeting_id, last_message_at) values ('" + UUID.randomUUID() + "', '" + meetingId + "', now())");
        assertThatThrownBy(() -> execute(ds, "insert into meeting_conversation (id, meeting_id, last_message_at, is_default) values ('"
                + UUID.randomUUID() + "', '" + meetingId + "', now(), true)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_meeting_conversation_default");
    }

    private static void execute(DataSource ds, String sql) throws SQLException {
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.executeUpdate(sql);
        }
    }
}
