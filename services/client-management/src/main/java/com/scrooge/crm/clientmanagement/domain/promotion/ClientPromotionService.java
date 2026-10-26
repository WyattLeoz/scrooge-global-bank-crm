package com.scrooge.crm.clientmanagement.domain.promotion;

import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.security.*;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Root authorization is checked independently on every delegated request, without activity renewal. */
@Service
public class ClientPromotionService {
    private final CurrentUserAuthorizationPort authorization;
    private final PromotionIntentPort intents;
    private final AssignmentGuardPort assignments;
    private final ClientOwnershipTransferPort transfers;
    private final LegalEntityContext entity;

    public ClientPromotionService(CurrentUserAuthorizationPort authorization, PromotionIntentPort intents,
            AssignmentGuardPort assignments, ClientOwnershipTransferPort transfers,
            LegalEntityContext entity) {
        this.authorization = authorization;
        this.intents = intents;
        this.assignments = assignments;
        this.transfers = transfers;
        this.entity = entity;
    }

    public AssignmentGuardPort.AssignmentState block(AccessTokenIdentity identity, UUID id, UUID agent) {
        requireRoot(identity);
        requireIntent(agent, id, Set.of("PENDING", "BLOCKED", "READY"));
        return assignments.block(entity.id(), id, agent);
    }

    public AssignmentGuardPort.AssignmentState current(AccessTokenIdentity identity, UUID id) {
        requireRoot(identity);
        return assignments.current(entity.id(), id);
    }

    public void cancel(AccessTokenIdentity identity, UUID id, UUID agent) {
        requireRoot(identity);
        requireIntent(agent, id, Set.of("CANCELLING", "CANCELLED"));
        assignments.cancel(entity.id(), id, agent);
    }

    public void releaseCompleted(AccessTokenIdentity identity, UUID id, UUID agent) {
        requireRoot(identity);
        var intent = intents.current(agent);
        if (intent == null || !"ADMIN".equals(intent.targetRole()) || !"COMPLETED".equals(intent.status())
                || !id.equals(intent.transitionId()) || !agent.equals(intent.targetUserId())) {
            throw DomainException.conflict("Only a completed promotion of a current Admin may be released");
        }
        // Retain the terminal tombstone so a delayed block call cannot reactivate this transition.
        assignments.cancel(entity.id(), id, agent);
    }

    /** Moves the promoted Agent's remaining clients to a receiving Agent while the handover is open. */
    public TransferState transfer(AccessTokenIdentity identity, UUID transitionId, UUID sourceAgentId, UUID targetAgentId,
            String correlationId, UUID operationId) {
        AuthorizationDecision root = requireRoot(identity);
        var intent = requireIntent(sourceAgentId, transitionId, Set.of("TRANSFERRING"));
        if (targetAgentId.equals(sourceAgentId)) throw new ClientOwnershipTargetIneligibleException();
        if (!targetAgentId.equals(intent.transferTargetAgentId())) throw DomainException.conflict("Transfer receiver mismatch");
        if (!operationId.equals(intent.transferOperationId())) throw DomainException.conflict("Transfer operation mismatch");
        var outcome = transfers.transfer(entity.id(), transitionId, sourceAgentId, targetAgentId, root.userId(), correlationId, operationId);
        if (outcome.refusal() == ClientOwnershipTransferPort.Refusal.INELIGIBLE_TARGET) throw new ClientOwnershipTargetIneligibleException();
        if (outcome.refusal() != null) throw DomainException.conflict("The saved transfer attempt was refused; refresh the handover");
        return new TransferState(transitionId, sourceAgentId, true, outcome.remainingAssignmentCount(), outcome.transferredCount(), operationId);
    }

    private AuthorizationDecision requireRoot(AccessTokenIdentity identity) {
        if (identity == null) throw new ClientForbiddenException();
        AuthorizationDecision decision;
        try {
            decision = authorization.check(new AuthorizationCheck(identity.subject(), identity.originJti(), identity.authTime(), false, false));
        } catch (AuthorizationDependencyException failure) {
            throw new DependencyUnavailableException("User Management", failure);
        }
        if (!decision.granted() || decision.role() != UserRole.ROOT_ADMIN || decision.accountStatus() != UserAccountStatus.ACTIVE) {
            throw new ClientForbiddenException();
        }
        return decision;
    }

    private PromotionIntentPort.PromotionIntent requireIntent(UUID agent, UUID id, Set<String> allowed) {
        var intent = intents.current(agent);
        if (intent == null || !"AGENT".equals(intent.targetRole()) || !id.equals(intent.transitionId())
                || !agent.equals(intent.targetUserId()) || !allowed.contains(intent.status())) {
            throw DomainException.conflict("The promotion intent does not permit this handover action");
        }
        return intent;
    }

    /** The confirmed result of a bulk ownership transfer, as reported to User Management. */
    public record TransferState(UUID transitionId, UUID agentUserId, boolean blockActive, int remainingAssignmentCount,
            int transferredCount, UUID operationId) {}
}
