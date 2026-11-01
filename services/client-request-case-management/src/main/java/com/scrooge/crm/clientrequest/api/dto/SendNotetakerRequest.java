package com.scrooge.crm.clientrequest.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** {@code clientAgreed}: the agent confirms the client agreed to the notetaker joining and transcribing the call. */
public record SendNotetakerRequest(
    @NotBlank @Size(max = 1024) String eventId,
    @NotBlank @Size(max = 100) String clientId,
    @NotNull Boolean clientAgreed) {
}
