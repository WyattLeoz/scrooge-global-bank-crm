package com.scrooge.crm.clientmanagement.infrastructure.promotion;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The one guard-row lock every assignment path acquires: create, block, cancel and transfer. */
@Component
class AgentAssignmentGuardLocks {

    private final JdbcTemplate jdbc;

    AgentAssignmentGuardLocks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Creates the guard row if absent and locks it, returning its active transition ID or null. */
    UUID lock(String legalEntityId, String agentUserId) {
        jdbc.update("INSERT INTO agent_assignment_guard (legal_entity_id, agent_user_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                legalEntityId, agentUserId);
        return jdbc.queryForObject(
                "SELECT active_transition_id FROM agent_assignment_guard WHERE legal_entity_id = ? AND agent_user_id = ? FOR UPDATE",
                (rs, row) -> rs.getObject(1, UUID.class), legalEntityId, agentUserId);
    }
}
