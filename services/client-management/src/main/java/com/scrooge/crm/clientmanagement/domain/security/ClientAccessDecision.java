package com.scrooge.crm.clientmanagement.domain.security;

import java.time.Instant;
import java.util.UUID;

public record ClientAccessDecision(
    boolean allowed,
    UUID clientId,
    String legalEntityId,
    ClientAccessAction action,
    String reason,
    Instant checkedAt
) {

    public static ClientAccessDecision allowed(
        UUID clientId,
        String legalEntityId,
        ClientAccessAction action,
        Instant checkedAt
    ) {
        return new ClientAccessDecision(true, clientId, legalEntityId, action, null, checkedAt);
    }

    public static ClientAccessDecision denied(
        UUID clientId,
        String legalEntityId,
        ClientAccessAction action,
        String reason,
        Instant checkedAt
    ) {
        return new ClientAccessDecision(false, clientId, legalEntityId, action, reason, checkedAt);
    }
}
