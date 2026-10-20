package com.scrooge.crm.clientmanagement.domain.promotion;

import java.util.UUID;

public interface AssignmentGuardPort {
    void assertCanAssign(String legalEntityId, String agentUserId);
    AssignmentState block(String legalEntityId, UUID transitionId, UUID agentUserId);
    AssignmentState current(String legalEntityId, UUID transitionId);
    void cancel(String legalEntityId, UUID transitionId, UUID agentUserId);

    record AssignmentState(UUID transitionId, UUID agentUserId, boolean blockActive, int remainingAssignmentCount) {}
}
