package com.scrooge.crm.meetingcopilot.api.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Opens a prep workspace for one of the calling Agent's clients - serves POST /api/v1/meetings. */
public record StartMeetingPrepRequest(@NotNull UUID clientId) {
}
