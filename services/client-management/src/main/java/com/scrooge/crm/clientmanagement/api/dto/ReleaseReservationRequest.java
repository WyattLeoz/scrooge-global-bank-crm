package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Optional payload providing context for releasing a reservation")
public record ReleaseReservationRequest(
    @Schema(description = "Reason code explaining why account creation was aborted", example = "ACCOUNT_CREATION_FAILED", nullable = true)
    String reason
) {
}
