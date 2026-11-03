package com.scrooge.crm.clientrequest.domain.erasure;

import java.time.Instant;
import java.util.List;

/**
 * Blanks one client's personal data in this service's tables, in the caller's transaction. Rows already blank are left
 * as they are, so running it again changes nothing. Ids, statuses, times and the audit outbox are kept.
 */
public interface ClientErasureStore {

    /** Stands in for the client's name, which cannot be empty. */
    String ERASED_NAME = "Erased client";
    /** Stands in for text that cannot be empty: details, bodies, addresses, file names, drafts, notes. */
    String ERASED = "[erased]";

    Erased erase(String clientId, Instant now);

    /**
     * What the erasure found and changed.
     *
     * @param cases the client's cases (kept as tombstones)
     * @param changedRows rows blanked or deleted by this run; 0 when the client was already erased
     * @param storedKeys the documents bucket keys of the client's attachments, for the caller to delete; kept on the rows
     *                   so a run that stops before deleting them finds them again
     */
    record Erased(int cases, int changedRows, List<String> storedKeys) {

        public Erased {
            storedKeys = List.copyOf(storedKeys);
        }
    }
}
