package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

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
