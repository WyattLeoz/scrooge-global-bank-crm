package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.promotion.PromotionTransition;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionTransitionStatus;
import java.util.UUID;

/** The public, client-data-free view of a promotion handover. */
public record PromotionTransitionResponse(UUID transitionId, PromotionTransitionStatus status, UUID targetUserId, boolean blockActive, int remainingAssignmentCount, UUID transferTargetAgentId, UUID transferOperationId) {
    public static PromotionTransitionResponse from(PromotionTransition transition) {
        return new PromotionTransitionResponse(transition.id(), transition.status(), transition.targetUserId(), transition.blockActive(), transition.remainingAssignmentCount(), transition.transferTargetAgentId(), transition.transferOperationId());
    }
}
