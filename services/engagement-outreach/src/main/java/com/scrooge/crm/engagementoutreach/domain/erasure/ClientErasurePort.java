package com.scrooge.crm.engagementoutreach.domain.erasure;

import java.util.UUID;

/**
 * Removes the free text Outreach holds about one client in one legal entity, in the caller's
 * transaction. Ids, outcomes and times stay, so counts and the queue still resolve. Running it
 * again changes nothing.
 */
public interface ClientErasurePort {

    /** What one erasure changed. All zero when the client had nothing left to erase. */
    record Erased(int attemptNotes, int storedResponses, int closureReasons) {

        public static final Erased NOTHING = new Erased(0, 0, 0);
    }

    Erased erase(UUID clientId, String legalEntityId);
}
