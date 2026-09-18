package com.scrooge.crm.usermanagement.domain.clienttransition;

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

    /** Reads the current block state using the same stable transition ID. */
    ClientTransitionState findTransition(UUID transitionId);

    /** Cancels an uncompleted block; Client Service verifies that the target is still an Agent. */
    void cancelTransition(UUID transitionId, UUID agentUserId);
}
