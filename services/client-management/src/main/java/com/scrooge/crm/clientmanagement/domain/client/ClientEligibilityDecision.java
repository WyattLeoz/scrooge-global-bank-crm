package com.scrooge.crm.clientmanagement.domain.client;

import java.time.Instant;
import java.util.UUID;

public record ClientEligibilityDecision(
    boolean eligible,
    UUID clientId,
    String legalEntityId,
    String lifecycle,
    String verificationStatus,
    String reason,
    Instant checkedAt
) {

    public static ClientEligibilityDecision eligible(
        UUID clientId,
        String legalEntityId,
        String lifecycle,
        String verificationStatus,
        Instant checkedAt
    ) {
        return new ClientEligibilityDecision(
            true,
            clientId,
            legalEntityId,
            lifecycle,
            verificationStatus,
            null,
            checkedAt
        );
    }

    public static ClientEligibilityDecision ineligible(
        UUID clientId,
        String legalEntityId,
        String lifecycle,
        String verificationStatus,
        String reason,
        Instant checkedAt
    ) {
        return new ClientEligibilityDecision(
            false,
            clientId,
            legalEntityId,
            lifecycle,
            verificationStatus,
            reason,
            checkedAt
        );
    }
}
