package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.ClientNote;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "A note about a client, or a pinned fact",
    requiredProperties = {"noteId", "clientId", "authorId", "body", "pinned", "createdAt", "updatedAt", "recordVersion"})
public record ClientNoteResponse(
    @Schema(description = "Unique note identifier", format = "uuid")
    UUID noteId,

    @Schema(description = "Client identifier", format = "uuid")
    UUID clientId,

    @Schema(description = "User identifier of the Agent who wrote the note")
    String authorId,

    @Schema(description = "Note text; at most 160 characters when pinned", example = "Prefers calls after 6pm")
    String body,

    @Schema(description = "What the note is about, when given", nullable = true,
        allowableValues = {"PERSONAL", "FAMILY", "PREFERENCE", "FOLLOW_UP"})
    String kind,

    @Schema(description = "Whether the note is a pinned fact kept in view")
    boolean pinned,

    @Schema(description = "The day the Agent asked to be reminded about this note", nullable = true)
    LocalDate remindOn,

    @Schema(description = "When the note was written")
    Instant createdAt,

    @Schema(description = "When the note last changed")
    Instant updatedAt,

    @Schema(description = "Version for optimistic concurrency on edits", example = "0")
    long recordVersion
) {

    public static ClientNoteResponse from(ClientNote note) {
        return new ClientNoteResponse(
            note.noteId(),
            note.clientId(),
            note.authorId(),
            note.body(),
            note.kind() == null ? null : note.kind().name(),
            note.pinned(),
            note.remindOn(),
            note.createdAt(),
            note.updatedAt(),
            note.recordVersion()
        );
    }
}
