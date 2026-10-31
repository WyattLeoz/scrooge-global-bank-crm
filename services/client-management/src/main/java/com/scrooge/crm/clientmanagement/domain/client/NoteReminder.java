package com.scrooge.crm.clientmanagement.domain.client;

import java.time.LocalDate;
import java.util.UUID;

/** A note the Agent asked to be reminded about on {@code remindOn}. */
public record NoteReminder(UUID noteId, UUID clientId, String firstName, String lastName, String body, LocalDate remindOn) {
}
