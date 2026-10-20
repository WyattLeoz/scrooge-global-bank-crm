package com.scrooge.crm.clientmanagement.domain.promotion;

import java.util.UUID;

/** Confirms that a receiving Agent is a current, active Agent before clients move to them. */
public interface AgentEligibilityPort {

    void assertEligibleTarget(UUID targetUserId);
}
