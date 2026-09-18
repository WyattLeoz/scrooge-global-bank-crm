package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One dispatcher pass over the identity-command outbox.
 *
 * @param recoveredClaims stale claims returned to PENDING before this batch was claimed
 * @param claimed commands this pass claimed
 * @param failedCommandIds commands this pass ended in FAILED, for the operational alert
 */
public record IdentityDispatchResult(
        int recoveredClaims, int claimed, Map<IdentityCommandSettlement, Integer> settlements, List<UUID> failedCommandIds) {

    public IdentityDispatchResult {
        settlements = Map.copyOf(settlements);
        failedCommandIds = List.copyOf(failedCommandIds);
    }

    public int settled(IdentityCommandSettlement settlement) {
        return settlements.getOrDefault(settlement, 0);
    }

    /** A full batch suggests more work is waiting, so the scheduler keeps draining. */
    public boolean claimedFullBatch(int batchSize) {
        return claimed >= batchSize;
    }
}
