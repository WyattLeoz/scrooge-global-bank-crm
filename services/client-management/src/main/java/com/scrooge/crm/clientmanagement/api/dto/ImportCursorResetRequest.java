package com.scrooge.crm.clientmanagement.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ImportCursorResetRequest(
    @NotBlank @Size(max = 64) String sourceSystem,
    @Size(max = 2048) String targetCursor,
    @NotBlank @Size(max = 200) String reason
) {
}
