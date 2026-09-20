package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

@Schema(description = "Request payload for service-to-service client eligibility verification")
public record ClientEligibilityCheckRequest(
    @Schema(description = "Target client identifier", example = "f47ac10b-58cc-4372-a567-0e02b2c3d479")
    @NotNull(message = "clientId is required")
    UUID clientId,

    @Schema(description = "User identifier of the requesting agent attempting account creation", example = "8d6648bb-8a15-4b44-9a82-ca5f8d34beb1")
    @NotBlank(message = "requestingActorId is required")
    String requestingActorId,

    @Schema(description = "Hosting legal entity identifier", example = "SG-TEST-ENTITY")
    @NotBlank(message = "legalEntityId is required")
    String legalEntityId
) {
}
