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
 * What the final audit store did with a delivery attempt.
 *
 * <p>Four outcomes rather than a boolean, because the three failure modes need
 * different handling: a transient failure retries within the attempt budget, a
 * conflict must never retry, and an identical retry is already success.
 */
public enum AuditDeliveryOutcome {

    /** The store durably accepted a new event. */
    ACCEPTED,

    /**
     * The identical event is already present, so a previous attempt succeeded and
     * this process crashed before recording that. Treated as delivered - the point of
     * idempotency is that retrying converges rather than duplicating.
     */
    ALREADY_PRESENT,

    /**
     * A <em>different</em> event already holds this event ID. Terminal: retrying
     * cannot help, and replacing the stored record is exactly what must never
     * happen. The record is retained in a failed state for investigation.
     */
    CONFLICTED,

    /** The store could not be reached or refused transiently. Retryable. */
    UNAVAILABLE;

    public boolean isDelivered() {
        return this == ACCEPTED || this == ALREADY_PRESENT;
    }

    public boolean isRetryable() {
        return this == UNAVAILABLE;
    }
}
