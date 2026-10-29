package com.scrooge.crm.clientrequest.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AddMeetingNoteRequest(@NotBlank @Size(max = 200) String firefliesTranscriptId) {
}