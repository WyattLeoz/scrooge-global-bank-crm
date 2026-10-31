package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

@Schema(description = "Mark a reminder done, snooze it to a later day, or open it again", requiredProperties = {"status"})
public record SetReminderStateRequest(
    @Schema(allowableValues = {"DONE", "SNOOZED", "OPEN"}) @NotNull Status status,
    @Schema(description = "Required when snoozing: the day it comes back", nullable = true, example = "2026-11-09")
    LocalDate snoozedUntil
) {

    public enum Status { DONE, SNOOZED, OPEN }
}
