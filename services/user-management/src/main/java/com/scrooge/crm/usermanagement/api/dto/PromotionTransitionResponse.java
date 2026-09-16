package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.PromotionTransition;
import com.scrooge.crm.usermanagement.domain.PromotionTransitionStatus;
import java.util.UUID;

/** The public, client-data-free view of a promotion handover. */
public record PromotionTransitionResponse(UUID transitionId, PromotionTransitionStatus status) {
    public static PromotionTransitionResponse from(PromotionTransition transition) {
        return new PromotionTransitionResponse(transition.id(), transition.status());
    }
}
