package com.scrooge.crm.clientmanagement.domain.client;

import java.util.UUID;

public record AddClientNoteCommand(UUID clientId, String body, ClientNoteKind kind, boolean pinned) {
}
