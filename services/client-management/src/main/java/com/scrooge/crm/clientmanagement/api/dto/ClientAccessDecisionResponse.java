package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecision;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(requiredProperties = {"action", "allowed", "checkedAt", "clientId", "legalEntityId"})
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
