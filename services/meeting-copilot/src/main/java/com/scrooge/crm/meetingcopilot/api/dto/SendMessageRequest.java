package com.scrooge.crm.meetingcopilot.api.dto;

import jakarta.validation.constraints.NotBlank;

/** An Agent's chat message to the meeting copilot. */
public record SendMessageRequest(@NotBlank String content) {
}
