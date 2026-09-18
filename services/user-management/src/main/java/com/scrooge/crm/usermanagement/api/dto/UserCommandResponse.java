package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import java.util.UUID;

/**
 * An accepted command whose provider effect happens after the response. The ID is the identity
 * command's, stable across replays of the same {@code Idempotency-Key}.
 */
public record UserCommandResponse(UUID commandId, Status status) {

    public enum Status {
        ACCEPTED,
        COMPLETED
    }

    public static UserCommandResponse accepted(IdentityCommandOutbox command) {
        return new UserCommandResponse(command.id(), Status.ACCEPTED);
    }
}
