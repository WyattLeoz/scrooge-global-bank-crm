package com.scrooge.crm.clientmanagement.infrastructure.promotion;

import com.scrooge.crm.clientmanagement.domain.promotion.AgentEligibilityPort;
import com.scrooge.crm.clientmanagement.domain.promotion.ClientOwnershipTargetIneligibleException;
import java.util.Optional;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientConflictException;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.promotion.ClientOwnershipTransferPort;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The promotion ownership move. The source guard lock serializes it against creation, blocking and
 * cancellation; the target guard lock rejects an Agent who is themselves mid-handover; and the
 * clients are held for update so the move is all-or-nothing.
 */
@Component
public class PromotionOwnershipTransferStore implements ClientOwnershipTransferPort {

    private static final String REMAINING_ASSIGNMENTS =
            "SELECT count(*) FROM client WHERE legal_entity_id = ? AND owning_agent_id = ? AND lifecycle <> 'DELETED'";

    private final JdbcTemplate jdbc;
    private final AgentAssignmentGuardLocks guards;
    private final ClientRepository clients;
    private final AuditOutboxPort audits;
    private final PayloadEncryptionPort encryption;
    private final Clock clock;
    private final AgentEligibilityPort eligibility;

    public PromotionOwnershipTransferStore(JdbcTemplate jdbc, AgentAssignmentGuardLocks guards, ClientRepository clients,
            AuditOutboxPort audits, PayloadEncryptionPort encryption, Clock clock, AgentEligibilityPort eligibility) {
        this.jdbc = jdbc;
        this.guards = guards;
        this.clients = clients;
        this.audits = audits;
        this.encryption = encryption;
        this.clock = clock;
        this.eligibility = eligibility;
    }

    private Optional<TransferOutcome> receipt(String entity, UUID id, UUID source, UUID target, UUID operationId) {
        return jdbc.query("SELECT transition_id, source_agent_id, target_agent_id, transferred_count, refusal FROM promotion_transfer_receipt WHERE legal_entity_id = ? AND operation_id = ?",
                (rs, row) -> {
                    if (!id.equals(rs.getObject(1, UUID.class)) || !source.toString().equals(rs.getString(2)) || !target.toString().equals(rs.getString(3))) {
                        throw new ClientConflictException("Transfer receipt target mismatch");
                    }
                    String refusal = rs.getString(5);
                    return new TransferOutcome(rs.getInt(4), 0, refusal == null ? null : Refusal.valueOf(refusal));
                }, entity, operationId).stream().findFirst();
    }

    private TransferOutcome refuse(String entity, UUID id, UUID source, UUID target, UUID operationId, Refusal refusal) {
        jdbc.update("INSERT INTO promotion_transfer_receipt (legal_entity_id, operation_id, transition_id, source_agent_id, target_agent_id, transferred_count, refusal) VALUES (?, ?, ?, ?, ?, 0, ?)",
                entity, operationId, id, source.toString(), target.toString(), refusal.name());
        return new TransferOutcome(0, 0, refusal);
    }

    @Override
    @Transactional
    public TransferOutcome transfer(String legalEntityId, UUID transitionId, UUID sourceAgentId, UUID targetAgentId,
            UUID actorUserId, String correlationId, UUID operationId) {
        // Deterministic lock order: two crossing transfers cannot deadlock on each other's guards.
        String source = sourceAgentId.toString();
        String target = targetAgentId.toString();
        String first = source.compareTo(target) < 0 ? source : target;
        String second = source.compareTo(target) < 0 ? target : source;
        UUID firstActive = guards.lock(legalEntityId, first);
        UUID secondActive = guards.lock(legalEntityId, second);
        UUID sourceActive = first.equals(source) ? firstActive : secondActive;
        UUID targetActive = first.equals(target) ? firstActive : secondActive;

        var saved = receipt(legalEntityId, transitionId, sourceAgentId, targetAgentId, operationId);
        if (saved.isPresent()) return saved.get();
        if (!transitionId.equals(sourceActive) || targetActive != null) {
            return refuse(legalEntityId, transitionId, sourceAgentId, targetAgentId, operationId, Refusal.CONFLICT);
        }
        try {
            eligibility.assertEligibleTarget(targetAgentId);
        } catch (ClientOwnershipTargetIneligibleException ineligible) {
            return refuse(legalEntityId, transitionId, sourceAgentId, targetAgentId, operationId, Refusal.INELIGIBLE_TARGET);
        }

        List<Client> held = clients.findAllByLegalEntityIdAndOwningAgentIdAndLifecycleNot(
                legalEntityId, source, ClientLifecycle.DELETED);
        if (held.isEmpty()) {
            return refuse(legalEntityId, transitionId, sourceAgentId, targetAgentId, operationId, Refusal.CONFLICT);
        }

        Instant now = clock.instant();
        for (Client client : held) {
            client.transferOwnership(targetAgentId.toString(), now);
        }
        clients.saveAllAndFlush(held);
        for (Client client : held) {
            audits.append(auditEvent(client, legalEntityId, sourceAgentId, targetAgentId, actorUserId, correlationId, now));
        }

        jdbc.update("INSERT INTO promotion_transfer_receipt (legal_entity_id, operation_id, transition_id, source_agent_id, target_agent_id, transferred_count) VALUES (?, ?, ?, ?, ?, ?)",
                legalEntityId, operationId, transitionId, source, target, held.size());
        Long remaining = jdbc.queryForObject(REMAINING_ASSIGNMENTS, Long.class, legalEntityId, sourceAgentId.toString());
        return new TransferOutcome(held.size(), Math.toIntExact(remaining == null ? 0L : remaining));
    }

    private AuditEvent auditEvent(Client client, String legalEntityId, UUID sourceAgentId, UUID targetAgentId,
            UUID actorUserId, String correlationId, Instant now) {
        UUID eventId = UUID.randomUUID();
        String payload = "{\"clientId\":\"" + client.clientId().value()
                + "\",\"changes\":[{\"attribute\":\"owningAgentId\",\"before\":\"" + sourceAgentId
                + "\",\"after\":\"" + targetAgentId + "\"}]}";
        return new AuditEvent(
                eventId,
                "audit:transfer:" + client.clientId().value() + ":" + eventId,
                correlationId,
                legalEntityId,
                actorUserId.toString(),
                client.clientId().value(),
                AuditAction.UPDATE,
                AuditOutcome.SUCCESS,
                now,
                encryption.encrypt(payload));
    }
}
