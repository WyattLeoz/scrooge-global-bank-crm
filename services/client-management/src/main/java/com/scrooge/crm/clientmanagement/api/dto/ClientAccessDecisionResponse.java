package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.ClientAccessDecision;
import java.time.Instant;
import java.util.UUID;

public record ClientAccessDecisionResponse(
    boolean allowed,
    UUID clientId,
    String legalEntityId,
    String action,
    String reason,
    Instant checkedAt
) {

    public static ClientAccessDecisionResponse from(ClientAccessDecision decision) {
        return new ClientAccessDecisionResponse(
            decision.allowed(),
            decision.clientId(),
            decision.legalEntityId(),
            decision.action().name(),
            decision.reason(),
            decision.checkedAt()
        );
    }
}
