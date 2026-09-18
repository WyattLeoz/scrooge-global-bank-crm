package com.scrooge.crm.usermanagement.domain.session;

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

import java.time.Duration;
import java.time.Instant;

/**
 * Decides whether a CRM session is still valid, and whether a request may extend it.
 *
 * <p>Two independent deadlines apply, whichever falls first:
 * <ul>
 *   <li><b>Inactivity</b> - measured from the last qualifying user activity.</li>
 *   <li><b>Absolute</b> - measured from initial successful authentication, and
 *       never extended by activity or token refresh.</li>
 * </ul>
 *
 * <p>Both are enforced here, server-side, on every protected request. Browser
 * timers are a display concern and are never trusted. Nothing in this class
 * touches Spring, JPA or the clock directly, so every boundary is unit-testable.
 *
 * <p>Cognito cannot enforce either deadline: it has no inactivity concept at all,
 * and its refresh-token lifetime caps only the ability to obtain new tokens, not
 * the validity of an access token already issued.
 */
public record SessionPolicy(Duration inactivityTimeout, Duration absoluteTimeout) {

    /** Confirmed project settings. Not durations specified by the brief. */
    public static final Duration DEFAULT_INACTIVITY_TIMEOUT = Duration.ofMinutes(30);
    public static final Duration DEFAULT_ABSOLUTE_TIMEOUT = Duration.ofHours(8);

    public SessionPolicy {
        if (inactivityTimeout.isNegative() || inactivityTimeout.isZero()) {
            throw new IllegalArgumentException("inactivityTimeout must be positive");
        }
        if (absoluteTimeout.isNegative() || absoluteTimeout.isZero()) {
            throw new IllegalArgumentException("absoluteTimeout must be positive");
        }
        if (inactivityTimeout.compareTo(absoluteTimeout) > 0) {
            throw new IllegalArgumentException(
                    "inactivityTimeout must not exceed absoluteTimeout, otherwise it can never bind");
        }
    }

    public static SessionPolicy defaults() {
        return new SessionPolicy(DEFAULT_INACTIVITY_TIMEOUT, DEFAULT_ABSOLUTE_TIMEOUT);
    }

    /**
     * Evaluates a session snapshot.
     *
     * <p>The absolute deadline is checked before the inactivity deadline so that a
     * long-running session that is past both reports the ceiling it actually hit.
     *
     * <p>Deadlines are inclusive: a session is expired <em>at</em> the boundary, not
     * one instant after it. "Expire after 30 minutes" means 30:00 is already too late.
     */
    public SessionValidity evaluate(
            SessionStatus status, Instant authenticatedAt, Instant lastActivityAt, Instant now) {

        if (status == SessionStatus.TERMINATED) {
            return SessionValidity.TERMINATED;
        }
        if (!now.isBefore(authenticatedAt.plus(absoluteTimeout))) {
            return SessionValidity.EXPIRED_ABSOLUTE;
        }
        if (!now.isBefore(lastActivityAt.plus(inactivityTimeout))) {
            return SessionValidity.EXPIRED_INACTIVITY;
        }
        return SessionValidity.VALID;
    }

    /**
     * Whether a request may advance the inactivity deadline.
     *
     * <p>Both conditions are necessary and neither is sufficient. The endpoint
     * classification is server-owned and authoritative; the header is a signal the
     * server validates, never a trusted assertion. A client that sends the header
     * against an ineligible endpoint gains nothing, and a background poller hitting
     * an eligible endpoint without the header gains nothing either.
     *
     * <p>Token refresh never reaches this method: refresh is not a CRM request, and
     * must not extend a session under any circumstances.
     */
    public boolean qualifiesAsActivity(SessionActivity activity) {
        return activity.endpointEligible() && activity.userInitiated();
    }

    /**
     * The instant this session can no longer be extended, regardless of activity.
     * Exposed so callers can reason about the ceiling without recomputing it.
     */
    public Instant absoluteDeadline(Instant authenticatedAt) {
        return authenticatedAt.plus(absoluteTimeout);
    }

    /**
     * A session is inside its inactivity window at {@code now} only if its last activity is
     * strictly after this instant.
     *
     * <p>Equivalent to {@link #evaluate} at the boundary - {@code now < last + timeout} exactly
     * when {@code last > now - timeout} - so a database predicate built from it cannot disagree
     * with the in-memory verdict.
     */
    public Instant inactivityCutoff(Instant now) {
        return now.minus(inactivityTimeout);
    }

    /** A session is inside its absolute lifetime at {@code now} only if it authenticated strictly after this. */
    public Instant absoluteCutoff(Instant now) {
        return now.minus(absoluteTimeout);
    }
}
