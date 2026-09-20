package com.scrooge.crm.meetingcopilot.api.dto;

import jakarta.validation.constraints.NotBlank;

/** An Agent's post-meeting notes, used to draft a follow-up email. */
public record GenerateFollowUpRequest(@NotBlank String notes) {
}
