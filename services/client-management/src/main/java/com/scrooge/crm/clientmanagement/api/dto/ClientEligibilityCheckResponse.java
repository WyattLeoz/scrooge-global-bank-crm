package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "Minimal operational eligibility evaluation for account creation (zero PII)",
    requiredProperties = {"eligible", "clientId", "legalEntityId", "checkedAt"})
public record ClientEligibilityCheckResponse(
    @Schema(description = "True if the client is eligible for account creation (active, approved, owned by requesting actor, same legal entity)", example = "true")
    boolean eligible,

    @Schema(description = "Target client identifier", example = "f47ac10b-58cc-4372-a567-0e02b2c3d479")
    UUID clientId,

    @Schema(description = "Hosting legal entity identifier", example = "SG-TEST-ENTITY")
    String legalEntityId,

    @Schema(description = "Client lifecycle state (ACTIVE, INACTIVE, DELETED)", example = "ACTIVE", nullable = true)
    String lifecycle,

    @Schema(description = "Client verification status (APPROVED, UNVERIFIED)", example = "APPROVED", nullable = true)
    String verificationStatus,

    @Schema(description = "Reason code explaining ineligibility when eligible is false", example = "CLIENT_UNVERIFIED", nullable = true)
    String reason,

    @Schema(description = "Server timestamp when eligibility check was evaluated", example = "2026-09-19T03:00:00Z")
    Instant checkedAt
) {

    public static ClientEligibilityCheckResponse eligible(
        UUID clientId,
        String legalEntityId,
        String lifecycle,
        String verificationStatus,
        Instant checkedAt
    ) {
        return new ClientEligibilityCheckResponse(
            true,
            clientId,
            legalEntityId,
            lifecycle,
            verificationStatus,
            null,
            checkedAt
        );
    }

    public static ClientEligibilityCheckResponse ineligible(
        UUID clientId,
        String legalEntityId,
        String lifecycle,
        String verificationStatus,
        String reason,
        Instant checkedAt
    ) {
        return new ClientEligibilityCheckResponse(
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
