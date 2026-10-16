package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateCaseRequest(
    @NotNull RequestCategory category,
    @NotBlank @Size(max = 200) String clientName,
    @NotBlank @Size(max = 100) String clientRef,
    @NotBlank @Size(max = 5000) String details
) {
}