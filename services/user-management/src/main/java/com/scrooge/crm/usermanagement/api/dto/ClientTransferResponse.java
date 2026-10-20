package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.promotion.PromotionService.ClientTransferOutcome;

/** The refreshed transition plus the number of clients moved to the receiving Agent. */
public record ClientTransferResponse(PromotionTransitionResponse transition, int transferredCount) {

    public static ClientTransferResponse from(ClientTransferOutcome outcome) {
        return new ClientTransferResponse(PromotionTransitionResponse.from(outcome.transition()), outcome.transferredCount());
    }
}
