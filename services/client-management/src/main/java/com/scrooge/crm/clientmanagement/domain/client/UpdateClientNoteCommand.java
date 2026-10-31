package com.scrooge.crm.clientmanagement.domain.client;

import java.util.UUID;

/** A {@code null} body, kind or pinned leaves that part of the note as it is. */
public record UpdateClientNoteCommand(
    UUID clientId,
    UUID noteId,
    String body,
    ClientNoteKind kind,
    Boolean pinned,
    Long recordVersion
) {
}
