package com.scrooge.crm.meetingcopilot.api.dto;

import jakarta.validation.constraints.NotBlank;

/** An Agent's edit to a draft's body. */
public record EditDocumentRequest(@NotBlank String body) {
}
