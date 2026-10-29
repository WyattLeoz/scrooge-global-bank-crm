package com.scrooge.crm.clientrequest.domain.context;

import java.util.UUID;

/** Client Management, written to as the signed-in agent so it decides who may change which client. */
public interface ClientProfilePort {

    /**
     * Applies {@code changes} on top of the client's current profile. Applying the same changes twice leaves the same profile.
     *
     * @throws ProfileUpdateException if the client cannot be changed by this agent, the values are refused, or the service cannot answer
     */
    void apply(UUID clientId, ProfileChanges changes);
}
