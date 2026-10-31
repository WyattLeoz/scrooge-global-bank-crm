package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.ClientNoteKind;
import com.scrooge.crm.clientmanagement.domain.client.UpdateClientNoteCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "Changes to a note; an omitted field stays as it is", requiredProperties = {"recordVersion"})
public record UpdateClientNoteRequest(
    @Schema(description = "New note text", nullable = true)
    @Size(max = 2000) String body,

    @Schema(description = "New kind", nullable = true)
    ClientNoteKind kind,

    @Schema(description = "Pin or unpin the note", nullable = true)
    Boolean pinned,

    @Schema(description = "New reminder date", nullable = true, example = "2027-01-04")
    LocalDate remindOn,

    @Schema(description = "Remove the reminder date", nullable = true)
    Boolean clearRemindOn,

    @Schema(description = "The note's current recordVersion", example = "0")
    @NotNull Long recordVersion
) {

    public UpdateClientNoteCommand toCommand(UUID clientId, UUID noteId) {
        return new UpdateClientNoteCommand(clientId, noteId, body, kind, pinned, remindOn,
            Boolean.TRUE.equals(clearRemindOn), recordVersion);
    }
}
