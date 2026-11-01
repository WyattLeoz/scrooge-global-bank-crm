package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Proves the upgrade preserves V16 rows and validates the newly enforced relationships. */
@Testcontainers(disabledWithoutDocker = true)
class PromotionSchemaMigrationIT {
    @Test
    void upgradePreservesExistingBlocksAndCancelledAttempts() throws Exception {
        // An empty database of its own: this test migrates step by step from version 16.
        var database = ScratchDatabase.create("promotion_upgrade");
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        // A session lock, as the service and the migration image use: V27 builds an index concurrently, which would wait
        // forever on the transaction Flyway's default lock keeps open.
        var configuration = Flyway.configure().dataSource(source).defaultSchema("client_management")
                .schemas("client_management").locations("classpath:db/migration/client-management")
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
        configuration.target("16").load().migrate();
        var jdbc = new JdbcTemplate(source);
        UUID activeId = UUID.randomUUID();
        UUID cancelledId = UUID.randomUUID();
        jdbc.update("INSERT INTO client_management.agent_assignment_guard (legal_entity_id, agent_user_id) VALUES ('SG','agent-a'),('SG','agent-b')");
        jdbc.update("INSERT INTO client_management.agent_promotion_transition (id, legal_entity_id, agent_user_id, cancelled) VALUES (?,'SG','agent-a',false),(?,'SG','agent-b',true)",
                activeId, cancelledId);
        jdbc.update("UPDATE client_management.agent_assignment_guard SET active_transition_id = ? WHERE agent_user_id = 'agent-a'", activeId);

        configuration.target("latest").load().migrate();

        assertThat(jdbc.queryForObject("SELECT active_transition_id FROM client_management.agent_assignment_guard WHERE agent_user_id = 'agent-a'", UUID.class)).isEqualTo(activeId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM client_management.agent_assignment_guard WHERE created_at IS NOT NULL AND updated_at >= created_at", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT cancelled_at IS NULL FROM client_management.agent_promotion_transition WHERE id = ?", Boolean.class, activeId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT cancelled AND cancelled_at = created_at AND updated_at >= cancelled_at FROM client_management.agent_promotion_transition WHERE id = ?", Boolean.class, cancelledId)).isTrue();
        assertThatThrownBy(() -> jdbc.update("UPDATE client_management.agent_assignment_guard SET active_transition_id = ? WHERE agent_user_id = 'agent-b'", activeId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE client_management.agent_promotion_transition SET cancelled_at = null WHERE id = ?", cancelledId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
