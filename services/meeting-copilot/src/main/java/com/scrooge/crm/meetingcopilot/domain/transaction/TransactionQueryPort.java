package com.scrooge.crm.meetingcopilot.domain.transaction;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Read-only access to Scrooge Global Bank transaction data.
 *
 * <p>The transaction service authorises no individual Agent - it accepts a service credential - so
 * the access decision belongs to the caller: only ever pass a client the Agent has been granted
 * (invariant 1, {@code ClientAccessGrant}). Implementations must not widen that.
 *
 * <p>Fails by throwing, never by returning a stand-in: an unreachable or unconfigured source must read
 * as "unavailable", not as "this client has no transactions".
 */
public interface TransactionQueryPort {

    /** The client's transactions at or after {@code since}, newest first. */
    List<TransactionSummary> summarize(UUID clientId, Instant since);

    /** Whether the transaction service is configured at all; an unconfigured source is not offered to the model. */
    boolean isAvailable();
}
