package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

@Schema(description = "Internal request for a client-scoped Account Management access decision")
public record ClientAccessDecisionRequest(
    @NotNull UUID clientId,
    @NotBlank String requestingActorId,
    @NotBlank String legalEntityId,
    @NotNull ClientAccessAction action
) {
}
