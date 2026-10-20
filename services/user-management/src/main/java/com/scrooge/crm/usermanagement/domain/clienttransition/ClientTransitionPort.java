package com.scrooge.crm.usermanagement.domain.clienttransition;

import com.scrooge.crm.usermanagement.domain.CorrelationId;

import java.util.UUID;

/**
 * The narrow synchronous boundary User Management uses for an Agent-to-Admin handover.
 *
 * <p>Implementations must never return client identities or business data. The block state and
 * remaining count are sufficient to decide whether a promotion may complete.
 */
public interface ClientTransitionPort {

    /** Creates or replays the Client Service assignment block for this stable transition. */
    ClientTransitionState blockAssignments(UUID transitionId, UUID agentUserId);

    /** Moves or replays one durable transfer attempt, preserving its initiating correlation ID. */
    ClientTransferResult transferAssignments(UUID transitionId, UUID agentUserId, UUID targetAgentId, UUID operationId, CorrelationId correlationId);

    /** Reads readiness bound to both the stable transition ID and its expected Agent. */
    ClientTransitionState findTransition(UUID transitionId, UUID agentUserId);

    /** Cancels an uncompleted block; Client Service verifies that the target is still an Agent. */
    void cancelTransition(UUID transitionId, UUID agentUserId);
}
