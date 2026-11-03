package com.scrooge.crm.engagementoutreach.domain.erasure;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Client Management erased a client: their personal data is gone there, and Outreach must remove
 * what it holds about them.
 *
 * @param eventId Client Management's id for the erasure event
 * @param legalEntityId the legal entity the client belonged to
 * @param erasedAt when Client Management erased the client
 */
public record ClientErasure(UUID eventId, UUID clientId, String legalEntityId, Instant erasedAt) {

    public ClientErasure {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(legalEntityId, "legalEntityId");
        Objects.requireNonNull(erasedAt, "erasedAt");
    }
}
