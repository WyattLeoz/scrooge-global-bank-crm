package com.scrooge.crm.clientmanagement.domain.client;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A {@code null} body, kind, pinned or remindOn leaves that part of the note as it is.
 * {@code clearRemindOn} removes the reminder date.
 */
public record UpdateClientNoteCommand(
    UUID clientId,
    UUID noteId,
    String body,
    ClientNoteKind kind,
    Boolean pinned,
    LocalDate remindOn,
    boolean clearRemindOn,
    Long recordVersion
) {
}
