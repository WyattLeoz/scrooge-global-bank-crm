package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.AddClientNoteCommand;
import com.scrooge.crm.clientmanagement.domain.client.ClientNoteKind;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "A new note, or a pinned fact when pinned is true", requiredProperties = {"body"})
public record AddClientNoteRequest(
    @Schema(description = "Note text; at most 160 characters when pinned", example = "Daughter starts university in August")
    @NotBlank @Size(max = 2000) String body,

    @Schema(description = "What the note is about", nullable = true)
    ClientNoteKind kind,

    @Schema(description = "Pin it as a short fact kept in view", defaultValue = "false")
    Boolean pinned,

    @Schema(description = "Remind the Agent about this note on this day", nullable = true, example = "2027-01-04")
    LocalDate remindOn
) {

    public AddClientNoteCommand toCommand(UUID clientId) {
        return new AddClientNoteCommand(clientId, body, kind, Boolean.TRUE.equals(pinned), remindOn);
    }
}
