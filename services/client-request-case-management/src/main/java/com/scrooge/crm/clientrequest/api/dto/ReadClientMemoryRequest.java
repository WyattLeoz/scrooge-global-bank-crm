package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/**
 * @param agentSpeaker which of the transcript's speakers is the agent; not used for a debrief
 * @param meetingDate the day of the conversation; today when absent
 */
public record ReadClientMemoryRequest(
    @NotBlank @Size(max = 100) String clientId,
    @NotNull ClientMemoryService.Source source,
    @NotBlank @Size(max = 200_000) String text,
    @Size(max = 200) String agentSpeaker,
    LocalDate meetingDate
) {
}
