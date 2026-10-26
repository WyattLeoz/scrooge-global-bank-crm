package com.scrooge.crm.clientmanagement.infrastructure.promotion;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientReassignment;
import com.scrooge.crm.clientmanagement.domain.client.ClientReassignmentPort;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.promotion.AgentEligibilityPort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates guard locks, atomic ownership writes and durable request replay. */
@Component
public class ManualClientReassignmentStore implements ClientReassignmentPort {
    private final JdbcTemplate jdbc;
    private final AgentAssignmentGuardLocks guards;
    private final ClientRepository clients;
    private final AgentEligibilityPort eligibility;
    private final ClientOperationAuthorizationService authorization;
    private final OwnershipChangeWriter writer;

    public ManualClientReassignmentStore(JdbcTemplate jdbc, AgentAssignmentGuardLocks guards,
            ClientRepository clients, AgentEligibilityPort eligibility,
            ClientOperationAuthorizationService authorization, OwnershipChangeWriter writer) {
        this.jdbc = jdbc;
        this.guards = guards;
        this.clients = clients;
        this.eligibility = eligibility;
        this.authorization = authorization;
        this.writer = writer;
    }

    @Override
    @Transactional
    public int transfer(Actor supplied, ClientReassignment command, String key, String correlationId) {
        Actor actor = authorization.reauthorizeReassignment(supplied, correlationId);
        String entity = actor.legalEntityId();
        String payload = command.toString(); // Canonical record: sorted IDs and explicit all-clients flag.
        // Serialize a key even if concurrent retries choose different source/target guards.
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", Object.class, entity + ":reassign:" + key);
        var receipt = jdbc.query("SELECT actor_id, request_payload, transferred_count FROM client_reassignment_receipt WHERE legal_entity_id = ? AND request_key = ?",
                (rs, row) -> {
                    if (!actor.userId().equals(rs.getObject(1, UUID.class)) || !payload.equals(rs.getString(2))) {
                        throw DomainException.conflict("Idempotency key was already used for another reassignment");
                    }
                    return rs.getInt(3);
                }, entity, key);
        if (!receipt.isEmpty()) return receipt.getFirst();

        String source = command.sourceAgentId().toString();
        String target = command.targetAgentId().toString();
        String first = source.compareTo(target) < 0 ? source : target;
        String second = first.equals(source) ? target : source;
        UUID firstGuard = guards.lock(entity, first);
        UUID secondGuard = guards.lock(entity, second);
        if (firstGuard != null || secondGuard != null) {
            throw DomainException.conflict("Use the promotion handover while either Agent has a promotion in progress");
        }
        eligibility.assertEligibleTarget(command.targetAgentId());
        List<Client> held;
        if (command.allClients()) {
            held = clients.findAllByLegalEntityIdAndOwningAgentIdAndLifecycleNot(entity, source, ClientLifecycle.DELETED);
        } else {
            held = command.clientIds().stream().map(id -> clients
                .findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(entity, source, id, ClientLifecycle.DELETED)
                .orElseThrow(() -> DomainException.conflict("A selected client is unavailable or has changed owner; refresh the list")))
                .toList();
        }
        writer.transfer(held, entity, command.sourceAgentId(), command.targetAgentId(), actor.userId(), correlationId);
        jdbc.update("INSERT INTO client_reassignment_receipt (legal_entity_id, request_key, actor_id, request_payload, transferred_count) VALUES (?, ?, ?, ?, ?)",
                entity, key, actor.userId(), payload, held.size());
        return held.size();
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> owners(Actor supplied, String correlationId) {
        Actor actor = authorization.reauthorizeReassignment(supplied, correlationId);
        return jdbc.queryForList("SELECT DISTINCT owning_agent_id FROM client WHERE legal_entity_id = ? AND lifecycle <> 'DELETED' ORDER BY owning_agent_id",
                String.class, actor.legalEntityId());
    }
}
