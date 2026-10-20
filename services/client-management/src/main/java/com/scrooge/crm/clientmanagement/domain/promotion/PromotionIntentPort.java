package com.scrooge.crm.clientmanagement.domain.promotion;

import java.util.UUID;

public interface PromotionIntentPort {
    PromotionIntent current(UUID agentUserId);
    record PromotionIntent(String targetRole, UUID transitionId, UUID targetUserId, String status, UUID transferTargetAgentId, UUID transferOperationId) {
        public PromotionIntent(String role, UUID id, UUID user, String status) { this(role, id, user, status, null, null); }
    }
}
