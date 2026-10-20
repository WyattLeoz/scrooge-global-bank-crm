package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import java.util.UUID;

/** A queued recovery and its server-generated, non-secret audit reference. */
public record MfaRecoveryResponse(UUID commandId, UserCommandResponse.Status status, String recoveryReference) {
    public static MfaRecoveryResponse accepted(IdentityCommandOutbox command) {
        return new MfaRecoveryResponse(command.id(), UserCommandResponse.Status.ACCEPTED, command.id().toString());
    }
}
