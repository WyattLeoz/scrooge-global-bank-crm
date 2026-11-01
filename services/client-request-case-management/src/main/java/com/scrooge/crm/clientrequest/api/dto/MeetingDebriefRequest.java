package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.memory.MeetingDebrief;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record MeetingDebriefRequest(
    @NotBlank @Size(max = 1024) String eventId,
    @NotBlank @Size(max = 100) String clientId,
    @NotNull MeetingDebrief.Outcome outcome) {
}
