package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.VerifyClientCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(description = "Manual onboarding verification request payload")
public record VerifyClientRequest(
    @Schema(description = "Expected profile record version for optimistic concurrency control", example = "0")
    Long profileVersion,

    @Schema(description = "Alias for profileVersion", example = "0")
    Long expectedVersion
) {

    public Long resolvedVersion() {
        return profileVersion != null ? profileVersion : expectedVersion;
    }

    public VerifyClientCommand toCommand(UUID clientId) {
        return new VerifyClientCommand(clientId, resolvedVersion());
    }
}
