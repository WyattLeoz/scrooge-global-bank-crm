package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** @param proposedFrom set when the agent opens a case AI proposed from a client memory reading; null when entered by hand */
public record CreateCaseRequest(
    @NotNull RequestCategory category,
    @NotBlank @Size(max = 200) String clientName,
    @NotBlank @Size(max = 100) String clientRef,
    @NotBlank @Size(max = 5000) String details,
    ClientMemoryService.Source proposedFrom
) {
}
