package com.scrooge.crm.clientmanagement.infrastructure.promotion;

import com.scrooge.crm.clientmanagement.domain.promotion.AssignmentGuardPort;
import com.scrooge.crm.clientmanagement.domain.client.ClientConflictException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Assignment creation and block changes lock the same persistent per-Agent guard first.
 * Successful promotion deliberately retains the block: an Admin cannot receive clients.
 * Cancellation alone releases it; cancelled attempts remain as durable retry tombstones.
 */
@Component
public class JdbcPromotionAssignmentStore implements AssignmentGuardPort {
    private final JdbcTemplate jdbc;
    private final AgentAssignmentGuardLocks guards;
    public JdbcPromotionAssignmentStore(JdbcTemplate jdbc, AgentAssignmentGuardLocks guards) {
        this.jdbc = jdbc;
        this.guards = guards;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void assertCanAssign(String entity, String agent) {
        if (guards.lock(entity, agent) != null) throw new ClientConflictException("New client assignments are blocked during this Agent's promotion handover");
    }

    @Override
    @Transactional
    public AssignmentState block(String entity, UUID id, UUID agent) {
        UUID active = guards.lock(entity, agent.toString());
        jdbc.update("INSERT INTO agent_promotion_transition (id, legal_entity_id, agent_user_id) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", id, entity, agent.toString());
        var row = row(entity, id);
        if (!agent.equals(row.agent())) throw new ClientConflictException("Transition target mismatch");
        if (!row.cancelled()) {
            if (active != null && !active.equals(id)) throw new ClientConflictException("Another handover is already active");
            jdbc.update("UPDATE agent_assignment_guard SET active_transition_id = ?, updated_at = clock_timestamp() WHERE legal_entity_id = ? AND agent_user_id = ? AND active_transition_id IS DISTINCT FROM ?", id, entity, agent.toString(), id);
        }
        return state(entity, id, row, row.cancelled() ? null : id);
    }

    @Override
    @Transactional
    public AssignmentState current(String entity, UUID id) {
        var row = row(entity, id);
        UUID active = guards.lock(entity, row.agent().toString());
        return state(entity, id, row(entity, id), active);
    }

    @Override
    @Transactional
    public void cancel(String entity, UUID id, UUID agent) {
        guards.lock(entity, agent.toString());
        jdbc.update("INSERT INTO agent_promotion_transition (id, legal_entity_id, agent_user_id) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", id, entity, agent.toString());
        var row = row(entity, id);
        if (!agent.equals(row.agent())) throw new ClientConflictException("Transition target mismatch");
        jdbc.update("UPDATE agent_promotion_transition SET cancelled = true, cancelled_at = statement_timestamp(), updated_at = statement_timestamp() WHERE id = ? AND legal_entity_id = ? AND NOT cancelled", id, entity);
        jdbc.update("UPDATE agent_assignment_guard SET active_transition_id = null, updated_at = clock_timestamp() WHERE legal_entity_id = ? AND agent_user_id = ? AND active_transition_id = ?", entity, row.agent().toString(), id);
    }

    private Row row(String entity, UUID id) {
        return jdbc.query("SELECT agent_user_id, cancelled FROM agent_promotion_transition WHERE id = ? AND legal_entity_id = ?",
                (rs, number) -> new Row(UUID.fromString(rs.getString(1)), rs.getBoolean(2)), id, entity)
                .stream().findFirst().orElseThrow(() -> new ClientConflictException("The handover transition is unavailable"));
    }

    private AssignmentState state(String entity, UUID id, Row row, UUID active) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM client WHERE legal_entity_id = ? AND owning_agent_id = ? AND lifecycle <> 'DELETED'", Long.class, entity, row.agent().toString());
        return new AssignmentState(id, row.agent(), !row.cancelled() && id.equals(active), Math.toIntExact(count));
    }

    private record Row(UUID agent, boolean cancelled) {}
}
