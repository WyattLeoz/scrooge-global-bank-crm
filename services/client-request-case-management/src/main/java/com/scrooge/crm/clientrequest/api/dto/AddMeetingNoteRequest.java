package com.scrooge.crm.clientrequest.api.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** {@code transcriptId}: a meeting the notetaker heard, as the case's meeting lookup lists it. */
public record AddMeetingNoteRequest(@NotNull UUID transcriptId) {
}
