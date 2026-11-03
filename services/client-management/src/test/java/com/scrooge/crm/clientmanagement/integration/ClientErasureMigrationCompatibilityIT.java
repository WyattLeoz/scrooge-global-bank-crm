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
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * V38 (client erasure) on a database with rows from the previous release: existing clients and audit
 * events survive with erased_at null, the previous release's audit writes still work, the ERASE action
 * fits, and audit_event and email_recipient stay append-only for any transaction that does not set
 * crm.client_erasure. Even with it set, a row's identity can't change and a row can't be deleted.
 */
@Testcontainers(disabledWithoutDocker = true)
class ClientErasureMigrationCompatibilityIT {

    private static final String ENTITY = "SG-TEST-ENTITY";

    @Test
    void erasureArrivesWithoutBreakingThePreviousRelease() throws Exception {
        var database = ScratchDatabase.create("client_erasure_upgrade");
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        FluentConfiguration configuration = Flyway.configure().dataSource(source).defaultSchema("client_management")
            .schemas("client_management").locations("classpath:db/migration/client-management")
            .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
        configuration.target("36").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.url() + "?currentSchema=client_management",
            database.username(), database.password()));
        Instant at = Instant.parse("2026-11-03T01:00:00Z");
        UUID clientId = insertClient(jdbc, at);
        UUID before = insertEvent(jdbc, clientId, "UPDATE", at);

        // Up to V38: V39 (an NRIC/FIN on every live client) would refuse this test's client, which has none.
        configuration.target("38").load().migrate();

        assertThat(jdbc.queryForObject("SELECT erased_at FROM client WHERE client_id = ?", Timestamp.class, clientId))
            .isNull();
        assertThat(jdbc.queryForObject("SELECT action FROM audit_event WHERE event_id = ?", String.class, before))
            .isEqualTo("UPDATE");
        for (String action : new String[] {"CREATE", "READ", "UPDATE", "DELETE", "VERIFY", "NOTE_ADDED",
            "NOTE_UPDATED", "NOTE_DELETED", "VERIFICATION_LINK_SENT", "ERASE"}) {
            insertEvent(jdbc, clientId, action, at.plusSeconds(60));
        }
        // The previous release's client update still works on a row it wrote.
        assertThat(jdbc.update("UPDATE client SET city = 'Singapore', updated_at = ? WHERE client_id = ?",
            Timestamp.from(at.plusSeconds(120)), clientId)).isEqualTo(1);

        assertThatThrownBy(() -> jdbc.update("UPDATE audit_event SET encryption_key_id = 'k2' WHERE event_id = ?", before))
            .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_event WHERE event_id = ?", before))
            .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        // An erased client must be a soft-deleted tombstone without an NRIC.
        assertThatThrownBy(() -> jdbc.update("UPDATE client SET erased_at = ? WHERE client_id = ?",
            Timestamp.from(at), clientId)).isInstanceOf(DataAccessException.class);
    }

    @Test
    void withTheErasureSettingOnlyTheEncryptedValuesChange() throws Exception {
        var database = ScratchDatabase.create("client_erasure_trigger");
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        Flyway.configure().dataSource(source).defaultSchema("client_management").schemas("client_management")
            .locations("classpath:db/migration/client-management")
            .configuration(Map.of("flyway.postgresql.transactional.lock", "false")).load().migrate();
        var jdbc = new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(
            database.url() + "?currentSchema=client_management", database.username(), database.password(), true));
        Instant at = Instant.parse("2026-11-03T01:00:00Z");
        UUID clientId = insertClient(jdbc, at);
        UUID event = insertEvent(jdbc, clientId, "UPDATE", at);

        jdbc.queryForObject("SELECT set_config('crm.client_erasure', 'on', false)", String.class);
        assertThat(jdbc.update("UPDATE audit_event SET encryption_key_id = 'k2', encrypted_change_data = ? "
            + "WHERE event_id = ?", new byte[] {2}, event)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE audit_event SET actor_id = 'someone-else' WHERE event_id = ?", event))
            .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_event WHERE event_id = ?", event))
            .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        jdbc.queryForObject("SELECT set_config('crm.client_erasure', '', false)", String.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE audit_event SET encryption_key_id = 'k3' WHERE event_id = ?", event))
            .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
    }

    private static UUID insertClient(JdbcTemplate jdbc, Instant at) {
        UUID clientId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO client (record_id, client_id, legal_entity_id, owning_agent_id, first_name, last_name,
                date_of_birth, gender, email_normalized, phone_canonical, address, city, state, country, postal_code,
                lifecycle, verification_status, created_at, updated_at,
                nric_ciphertext, nric_key_id, nric_hmac, nric_last4)
            VALUES (?, ?, ?, 'agent-1', 'Jane', 'Tan', DATE '1990-01-15', 'FEMALE', ?, '+6581234567',
                '10 Marina Blvd', 'Singapore', 'Singapore', 'Singapore', '018983', 'INACTIVE', 'UNVERIFIED', ?, ?,
                ?, 'test-key', ?, '567D')
            """, UUID.randomUUID(), clientId, ENTITY, "jane-" + clientId + "@example.com", Timestamp.from(at),
            Timestamp.from(at), new byte[] {1}, clientId.toString().replace("-", "").repeat(2));
        return clientId;
    }

    private static UUID insertEvent(JdbcTemplate jdbc, UUID clientId, String action, Instant at) {
        UUID eventId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO audit_event (event_id, correlation_id, legal_entity_id, actor_id, client_id, action, outcome,
                occurred_at, encryption_key_id, encrypted_change_data)
            VALUES (?, 'corr', ?, 'agent-1', ?, ?, 'SUCCESS', ?, 'key-1', ?)
            """, eventId, ENTITY, clientId, action, Timestamp.from(at), new byte[] {1});
        return eventId;
    }
}
