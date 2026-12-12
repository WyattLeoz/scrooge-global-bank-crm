package com.scrooge.crm.meetingcopilot.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * V12 on a database that already holds connections to every provider: a V11 database with a Gmail, a Calendar, a
 * Google Drive and a Zoom credential (and handshakes), plus history that mentions them. The two removed providers
 * must disappear without taking anything else with them.
 *
 * <p>A fresh Postgres is migrated to V11 first and populated, and only then migrated on - an empty database can
 * never show that a delete did what it should and nothing more.
 */
@Testcontainers(disabledWithoutDocker = true)
class ConnectorCleanupMigrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void driveAndZoomConnectionsAreDeletedGmailCalendarAndHistoryAreKept() throws SQLException {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").target("11").load().migrate();

        UUID maya = UUID.randomUUID();
        UUID ben = UUID.randomUUID();
        for (String provider : List.of("GMAIL", "GOOGLE_CALENDAR", "GOOGLE_DRIVE", "ZOOM")) {
            insertCredential(ds, maya, provider, "null");
        }
        insertCredential(ds, ben, "ZOOM", "now()"); // already disconnected: still a stored token, still goes
        insertCredential(ds, ben, "GOOGLE_DRIVE", "null");
        insertState(ds, "a".repeat(64), "GMAIL");
        insertState(ds, "b".repeat(64), "GOOGLE_DRIVE");
        insertState(ds, "c".repeat(64), "ZOOM");

        // History that must survive: an audit event naming a removed provider, and a gathered item of the retired kind.
        execute(ds, "insert into copilot_event (id, actor_id, action, outcome, detail, occurred_at, correlation_id) values ('"
                + UUID.randomUUID() + "', '" + maya + "', 'CONNECTOR_CONNECTED', 'SUCCEEDED', 'GOOGLE_DRIVE', now(), 'corr-v12')");
        UUID meeting = UUID.randomUUID();
        UUID snapshot = UUID.randomUUID();
        execute(ds, "insert into meeting (id, agent_id, client_id, title, scheduled_start, scheduled_end, origin) values ('"
                + meeting + "', '" + maya + "', '" + UUID.randomUUID() + "', 'Quarterly review', now(), now() + interval '1 hour', 'CRM')");
        execute(ds, "insert into meeting_context_snapshot (id, meeting_id, built_at, item_count, budget_used) values ('"
                + snapshot + "', '" + meeting + "', now(), 1, 10)");
        execute(ds, "insert into context_item (id, snapshot_id, source_kind, source_ref, occurred_at, content, content_hash, ordinal) values ('"
                + UUID.randomUUID() + "', '" + snapshot + "', 'ZOOM_MEETING_NOTE', 'zoom-1', now(), 'Old call notes', '" + "e".repeat(64) + "', 0)");

        // Target 12, not the latest: V13 puts Zoom back, and this test is about what V12 itself did.
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").target("12").load().migrate();

        assertThat(providers(ds, "connector_credential")).as("only Gmail and Calendar are left, one live row each")
                .containsExactlyInAnyOrder("GMAIL", "GOOGLE_CALENDAR");
        assertThat(providers(ds, "connector_oauth_state")).containsExactly("GMAIL");
        assertThat(count(ds, "select count(*) from copilot_event where detail = 'GOOGLE_DRIVE'")).as("audit history is kept").isEqualTo(1);
        assertThat(count(ds, "select count(*) from context_item where source_kind = 'ZOOM_MEETING_NOTE'"))
                .as("old gathered items stay readable").isEqualTo(1);

        // And a removed provider can no longer be stored.
        assertThatThrownBy(() -> insertCredential(ds, UUID.randomUUID(), "ZOOM", "null"))
                .isInstanceOf(SQLException.class).hasMessageContaining("ck_connector_credential_provider");
        assertThatThrownBy(() -> insertState(ds, "f".repeat(64), "GOOGLE_DRIVE"))
                .isInstanceOf(SQLException.class).hasMessageContaining("ck_connector_oauth_state_provider");

        // V13 allows Zoom again but restores nothing: V12 deleted those tokens and they cannot be recovered.
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        assertThat(providers(ds, "connector_credential")).as("V13 inserts no connection")
                .containsExactlyInAnyOrder("GMAIL", "GOOGLE_CALENDAR");
        insertCredential(ds, UUID.randomUUID(), "ZOOM", "null"); // an Agent reconnecting Zoom
        assertThatThrownBy(() -> insertCredential(ds, UUID.randomUUID(), "GOOGLE_DRIVE", "null"))
                .isInstanceOf(SQLException.class).hasMessageContaining("ck_connector_credential_provider");
    }

    private static List<String> providers(DataSource ds, String table) throws SQLException {
        List<String> found = new ArrayList<>();
        try (Connection c = ds.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("select provider from " + table)) {
            while (rs.next()) {
                found.add(rs.getString(1));
            }
        }
        return found;
    }

    private static int count(DataSource ds, String sql) throws SQLException {
        try (Connection c = ds.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private static void insertCredential(DataSource ds, UUID agent, String provider, String disconnectedAt) throws SQLException {
        execute(ds, "insert into connector_credential (id, agent_id, provider, refresh_token_enc, key_id, granted_scopes, status, connected_at, disconnected_at) values ('"
                + UUID.randomUUID() + "', '" + agent + "', '" + provider + "', 'sealed', 'k1', 'scope', 'CONNECTED', now(), " + disconnectedAt + ")");
    }

    private static void insertState(DataSource ds, String stateHash, String provider) throws SQLException {
        execute(ds, "insert into connector_oauth_state (id, state_hash, agent_id, provider, binding_hash, code_verifier_enc, key_id, created_at, expires_at) values ('"
                + UUID.randomUUID() + "', '" + stateHash + "', '" + UUID.randomUUID() + "', '" + provider + "', '" + "c".repeat(64)
                + "', 'sealed', 'k1', now(), now() + interval '10 minutes')");
    }

    private static void execute(DataSource ds, String sql) throws SQLException {
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.executeUpdate(sql);
        }
    }
}
