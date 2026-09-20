package com.scrooge.crm.clientmanagement.domain;

import java.util.UUID;

public record VerifyClientCommand(
    UUID clientId,
    Long expectedVersion
) {

    public VerifyClientCommand {
        if (clientId == null) {
            throw new IllegalArgumentException("clientId is required");
        }
    }
}
