package com.scrooge.crm.clientrequest.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SendClientEmailRequest(
    @NotBlank @Size(max = 100) String clientId,
    @NotBlank @Size(max = 200) String subject,
    @NotBlank @Size(max = 20_000) String body
) {
}
