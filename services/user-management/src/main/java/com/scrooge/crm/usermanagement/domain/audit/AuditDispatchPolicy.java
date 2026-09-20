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

import java.time.Duration;
import java.time.Instant;

/**
 * Decides how often a failed audit delivery is retried, and when a claim has gone
 * stale.
 *
 * <p>Pure: no Spring, no I/O, no clock access. Every input arrives as a parameter,
 * which is what makes the three-attempt boundary testable exactly rather than
 * approximately.
 *
 * <p>After the attempt budget is spent the record is <b>retained in a failed
 * state</b> and an alert is raised. It is never discarded and never marked
 * delivered - an unavailable audit destination does not reverse an already committed
 * business operation, but it must not silently lose the event either.
 *
 * @param claimTimeout how long a claimed record may stay claimed before a crashed
 *        dispatcher is assumed and the record becomes reclaimable
 */
public record AuditDispatchPolicy(
        int batchSize, int maxAttempts, Duration retryBackoff, Duration claimTimeout) {

    /**
     * Three automatic retries is a confirmed client decision (Q&amp;A LCC11), not a
     * tunable. {@code AuditProperties} fails startup if configuration disagrees.
     */
    public static final int CONFIRMED_MAX_ATTEMPTS = 3;

    public AuditDispatchPolicy {
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be at least 1");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (retryBackoff.isNegative() || retryBackoff.isZero()) {
            throw new IllegalArgumentException("retryBackoff must be positive");
        }
        if (claimTimeout.isNegative() || claimTimeout.isZero()) {
            throw new IllegalArgumentException("claimTimeout must be positive");
        }
    }

    public static AuditDispatchPolicy defaults() {
        return new AuditDispatchPolicy(
                50, CONFIRMED_MAX_ATTEMPTS, Duration.ofSeconds(30), Duration.ofMinutes(2));
    }

    /**
     * Whether a record that has already used {@code attemptCount} attempts may have
     * another.
     *
     * <p>Exclusive: at {@code maxAttempts} the budget is spent. With the confirmed
     * value of three, attempts 1 and 2 permit a retry and attempt 3 does not.
     */
    public boolean permitsAnotherAttempt(int attemptCount) {
        return attemptCount < maxAttempts;
    }

    /**
     * When the next attempt becomes eligible.
     *
     * <p>Exponential, so a store that is down stays un-hammered while a brief blip
     * still clears quickly. Shifts rather than multiplies to keep the arithmetic
     * obviously overflow-free for the small attempt counts this policy permits.
     */
    public Instant nextAttemptAt(int attemptCount, Instant now) {
        int exponent = Math.max(0, attemptCount - 1);
        return now.plus(retryBackoff.multipliedBy(1L << exponent));
    }

    /** Claims made at or before this instant belong to a dispatcher presumed dead. */
    public Instant staleClaimCutoff(Instant now) {
        return now.minus(claimTimeout);
    }
}
