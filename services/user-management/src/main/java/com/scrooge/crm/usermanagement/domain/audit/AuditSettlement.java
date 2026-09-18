package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;
import com.scrooge.crm.usermanagement.domain.session.*;

/**
 * What settling one claimed audit outbox record did to it.
 *
 * <p>Distinct from {@link AuditDeliveryOutcome}, which is what the final store reported. The
 * two differ exactly where the outbox's own rules intervene: an {@code UNAVAILABLE} delivery
 * becomes either {@link #RETRY_SCHEDULED} or {@link #FAILED} depending on the attempt budget,
 * and any outcome becomes {@link #SKIPPED} when this dispatcher no longer owns the claim.
 */
public enum AuditSettlement {

    /** The final store confirmed durable acceptance, now or on an earlier attempt. */
    DELIVERED,

    /** Delivery failed with attempts remaining; the record is PENDING again with backoff. */
    RETRY_SCHEDULED,

    /** Delivery failed and the attempt budget is spent. Retained until redrive. */
    FAILED,

    /** The final store holds different content under this event ID. Retained until redrive. */
    CONFLICTED,

    /**
     * Nothing was changed: the claim had gone stale and been recovered by another dispatcher
     * before this one settled. The recovery already accounted for the attempt.
     */
    SKIPPED
}
