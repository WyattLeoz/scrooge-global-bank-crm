package com.scrooge.crm.clientrequest.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record StartSpeechRequest(@NotBlank @Size(max = 100) String clientId) {
}
