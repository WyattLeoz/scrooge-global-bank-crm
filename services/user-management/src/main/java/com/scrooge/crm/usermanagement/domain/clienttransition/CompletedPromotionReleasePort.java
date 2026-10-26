package com.scrooge.crm.usermanagement.domain.clienttransition;

import java.util.UUID;

/** Narrow demotion boundary; releasing a completed block never changes client ownership. */
public interface CompletedPromotionReleasePort {
    void releaseCompletedTransition(UUID transitionId, UUID agentUserId);
}
