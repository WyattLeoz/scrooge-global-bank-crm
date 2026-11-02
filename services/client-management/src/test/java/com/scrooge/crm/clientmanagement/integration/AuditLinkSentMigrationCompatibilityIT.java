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
 * V36 widens audit_event.action for VERIFICATION_LINK_SENT: events written at V35 survive, every
 * action the previous release writes is still accepted, the new one now fits, and anything else is
 * still refused.
 */
@Testcontainers(disabledWithoutDocker = true)
class AuditLinkSentMigrationCompatibilityIT {

    @Test
    void theNewActionArrivesWithoutBreakingThePreviousRelease() throws Exception {
        var database = ScratchDatabase.create("audit_link_sent_upgrade");
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        FluentConfiguration configuration = Flyway.configure().dataSource(source).defaultSchema("client_management")
            .schemas("client_management").locations("classpath:db/migration/client-management")
            .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
        configuration.target("35").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.url() + "?currentSchema=client_management",
            database.username(), database.password()));
        Instant at = Instant.parse("2026-11-03T01:00:00Z");
        UUID before = insertEvent(jdbc, "UPDATE", at);
        assertThatThrownBy(() -> insertEvent(jdbc, "VERIFICATION_LINK_SENT", at))
            .isInstanceOf(DataIntegrityViolationException.class);

        configuration.target("latest").load().migrate();

        assertThat(jdbc.queryForObject("SELECT action FROM audit_event WHERE event_id = ?", String.class, before))
            .isEqualTo("UPDATE");
        for (String action : new String[] {"CREATE", "READ", "UPDATE", "DELETE", "VERIFY", "NOTE_ADDED",
            "NOTE_UPDATED", "NOTE_DELETED", "VERIFICATION_LINK_SENT"}) {
            insertEvent(jdbc, action, at.plusSeconds(60));
        }
        assertThatThrownBy(() -> insertEvent(jdbc, "LINK_SENT", at))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** The insert both releases make, as PostgresAuditOutboxAdapter writes it. */
    private static UUID insertEvent(JdbcTemplate jdbc, String action, Instant at) {
        UUID eventId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO audit_event (event_id, correlation_id, legal_entity_id, actor_id, client_id, action, outcome,
                occurred_at, encryption_key_id, encrypted_change_data)
            VALUES (?, 'corr', 'SG-TEST-ENTITY', 'agent-1', ?, ?, 'SUCCESS', ?, 'key-1', ?)
            """, eventId, UUID.randomUUID(), action, Timestamp.from(at), new byte[] {1});
        return eventId;
    }
}
