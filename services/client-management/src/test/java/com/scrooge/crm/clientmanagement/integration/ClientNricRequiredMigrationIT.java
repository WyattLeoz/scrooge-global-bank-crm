package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * V39 requires an NRIC/FIN on every live client. It refuses to run, and changes nothing, while one is
 * missing; once none is, it applies, and the previous release (which maps the NRIC columns and never
 * clears them) keeps updating, handing over and deleting clients.
 */
@Testcontainers(disabledWithoutDocker = true)
class ClientNricRequiredMigrationIT {

    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final Instant AT = Instant.parse("2026-11-03T01:00:00Z");

    @Test
    void refusesWhileALiveClientHasNoNricThenAppliesOnceEveryOneHas() throws Exception {
        var database = ScratchDatabase.create("client_nric_required");
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        FluentConfiguration configuration = Flyway.configure().dataSource(source).defaultSchema("client_management")
            .schemas("client_management").locations("classpath:db/migration/client-management")
            .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
        configuration.target("34").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.url() + "?currentSchema=client_management",
            database.username(), database.password()));

        UUID live = insertClient(jdbc, "live@example.com", "+6581000001", null);
        UUID deleted = insertClient(jdbc, "deleted@example.com", "+6581000002", null);
        jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = ? WHERE client_id = ?", Timestamp.from(AT), deleted);

        assertThatThrownBy(() -> configuration.target("latest").load().migrate())
            .isInstanceOf(FlywayException.class)
            .hasMessageContaining("1 live client(s) have no NRIC/FIN");
        // V35 to V38 came before it and stay applied; V39 rolled back whole.
        assertThat(version(jdbc)).isEqualTo(38);
        assertThat(constraintExists(jdbc)).isFalse();

        // The Agent records the live client's NRIC/FIN; the soft-deleted one may stay without.
        jdbc.update("""
            UPDATE client SET nric_ciphertext = ?, nric_key_id = 'dev-v1', nric_hmac = ?, nric_last4 = '567D'
            WHERE client_id = ?""", new byte[] {1}, "ab".repeat(32), live);
        configuration.target("latest").load().migrate();
        assertThat(version(jdbc)).isGreaterThanOrEqualTo(39);
        assertThat(constraintExists(jdbc)).isTrue();

        // The previous release's writes still work: an edit, a handover, and a delete.
        jdbc.update("UPDATE client SET first_name = 'Janet', record_version = record_version + 1 WHERE client_id = ?", live);
        jdbc.update("UPDATE client SET owning_agent_id = 'agent-2' WHERE client_id = ?", live);
        jdbc.update("UPDATE client SET updated_at = ? WHERE client_id = ?", Timestamp.from(AT.plusSeconds(60)), deleted);
        UUID next = insertClient(jdbc, "next@example.com", "+6581000003", "cd".repeat(32));
        jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = ? WHERE client_id = ?", Timestamp.from(AT), next);

        // And a live client without one is refused.
        assertThatThrownBy(() -> insertClient(jdbc, "none@example.com", "+6581000004", null))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
            UPDATE client SET lifecycle = 'INACTIVE', deleted_at = NULL WHERE client_id = ?""", deleted))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static UUID insertClient(JdbcTemplate jdbc, String email, String phone, String hmac) {
        UUID clientId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO client (record_id, client_id, legal_entity_id, owning_agent_id, first_name, last_name,
                date_of_birth, gender, email_normalized, phone_canonical, address, city, state, country, postal_code,
                lifecycle, verification_status, created_at, updated_at, record_version,
                nric_ciphertext, nric_key_id, nric_hmac, nric_last4)
            VALUES (?, ?, ?, 'agent-1', 'Jane', 'Tan', DATE '1990-01-15', 'FEMALE', ?, ?, '10 Marina Boulevard',
                'Singapore', 'Singapore', 'Singapore', '018983', 'INACTIVE', 'UNVERIFIED', ?, ?, 0, ?, ?, ?, ?)
            """, UUID.randomUUID(), clientId, ENTITY, email, phone, Timestamp.from(AT), Timestamp.from(AT),
            hmac == null ? null : new byte[] {1}, hmac == null ? null : "dev-v1", hmac, hmac == null ? null : "567D");
        return clientId;
    }

    private static int version(JdbcTemplate jdbc) {
        return jdbc.queryForObject(
            "SELECT max(version::int) FROM flyway_schema_history WHERE version IS NOT NULL AND success", Integer.class);
    }

    private static boolean constraintExists(JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_client_live_nric')", Boolean.class));
    }
}
