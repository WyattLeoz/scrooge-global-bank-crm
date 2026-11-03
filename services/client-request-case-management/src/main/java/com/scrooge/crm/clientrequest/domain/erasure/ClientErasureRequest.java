package com.scrooge.crm.clientrequest.domain.erasure;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Client Management erased a client: their personal data was anonymised there and a tombstone kept. Only ids and a
 * time; never anything about the client.
 *
 * @param eventId the business event's own id, for logs
 * @param clientId Client Management's id of the client, as cases hold it in {@code client_ref}
 * @param legalEntityId the legal entity the client belonged to, such as {@code sg}
 * @param erasedAt when Client Management erased them
 */
public record ClientErasureRequest(UUID eventId, UUID clientId, String legalEntityId, Instant erasedAt) {

    public ClientErasureRequest {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(legalEntityId, "legalEntityId");
        Objects.requireNonNull(erasedAt, "erasedAt");
    }
}
