package com.scrooge.crm.clientmanagement.infrastructure.transition;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Narrow machine-only assignment block used by User Management's promotion workflow. */
@RestController
@RequestMapping("/internal/v1/agent-assignment-transitions")
public class AgentAssignmentTransitionController {
    private final JdbcTemplate jdbc;

    public AgentAssignmentTransitionController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record StartRequest(UUID transitionId, UUID agentUserId) {}
    public record State(boolean blockActive, int remainingAssignmentCount) {}

    @PostMapping
    @Transactional
    public State block(@RequestBody StartRequest request) {
        if (request.transitionId() == null || request.agentUserId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String agent = request.agentUserId().toString();
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null, agent);
        jdbc.update("""
            insert into agent_assignment_block(transition_id,agent_user_id) values(?,?)
            on conflict (transition_id) do nothing
            """, request.transitionId(), request.agentUserId());
        UUID actual = jdbc.queryForObject("select agent_user_id from agent_assignment_block where transition_id=?",
                UUID.class, request.transitionId());
        if (!request.agentUserId().equals(actual)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "transition belongs to another agent");
        }
        return read(request.transitionId());
    }

    @GetMapping("/{transitionId}")
    @Transactional(readOnly = true)
    public State get(@PathVariable UUID transitionId) {
        return read(transitionId);
    }

    @DeleteMapping("/{transitionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void cancel(@PathVariable UUID transitionId, @RequestBody StartRequest request) {
        UUID actual = jdbc.query("select agent_user_id from agent_assignment_block where transition_id=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, transitionId);
        if (actual == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!actual.equals(request.agentUserId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "transition belongs to another agent");
        }
        jdbc.update("update agent_assignment_block set active=false where transition_id=?", transitionId);
    }

    private State read(UUID transitionId) {
        Map<String, Object> row = jdbc.query("""
            select agent_user_id,active from agent_assignment_block where transition_id=?
            """, rs -> rs.next() ? Map.of("agent", rs.getObject(1, UUID.class), "active", rs.getBoolean(2)) : null,
                transitionId);
        if (row == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String agent = row.get("agent").toString();
        Integer remaining = jdbc.queryForObject("""
            select count(*) from client where owning_agent_id=? and lifecycle <> 'DELETED'
            """, Integer.class, agent);
        return new State((Boolean) row.get("active"), remaining == null ? 0 : remaining);
    }
}
