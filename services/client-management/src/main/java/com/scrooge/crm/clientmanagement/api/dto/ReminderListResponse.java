package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.ClientReminderService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Schema(description = "The Agent's note reminders in a date range, and what they did about their reminders",
    requiredProperties = {"notes", "states"})
public record ReminderListResponse(List<NoteReminderResponse> notes, List<ReminderStateResponse> states) {

    @Schema(description = "A note the Agent asked to be reminded about",
        requiredProperties = {"noteId", "clientId", "clientName", "body", "remindOn"})
    public record NoteReminderResponse(
        @Schema(format = "uuid") UUID noteId,
        @Schema(format = "uuid") UUID clientId,
        @Schema(example = "Amelia Tan") String clientName,
        String body,
        LocalDate remindOn
    ) {
    }

    @Schema(description = "A reminder the Agent marked done or snoozed",
        requiredProperties = {"clientId", "key", "status", "updatedAt"})
    public record ReminderStateResponse(
        @Schema(format = "uuid") UUID clientId,
        @Schema(description = "Which reminder: its kind and occurrence", example = "BIRTHDAY:2026-11-05") String key,
        @Schema(allowableValues = {"DONE", "SNOOZED"}) String status,
        @Schema(nullable = true) LocalDate snoozedUntil,
        Instant updatedAt
    ) {
    }

    public static ReminderListResponse from(ClientReminderService.Reminders reminders) {
        return new ReminderListResponse(
            reminders.notes().stream().map(n -> new NoteReminderResponse(n.noteId(), n.clientId(),
                (n.firstName() + " " + n.lastName()).strip(), n.body(), n.remindOn())).toList(),
            reminders.states().stream().map(s -> new ReminderStateResponse(s.clientId(), s.reminderKey(),
                s.status().name(), s.snoozedUntil(), s.updatedAt())).toList()
        );
    }
}
