package com.scrooge.crm.usermanagement.domain.session;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records that the page holding a session went away, as the browser's best-effort
 * {@code pagehide} report says.
 *
 * <p>The mark ends nothing. It only refines how {@link SessionEndRecorder} describes the session's
 * end once a deadline has passed: as {@code PAGE_CLOSED}, dated at the mark, rather than as a
 * timeout. Any later request on the session clears it, in {@code AuthorizationCheckService}, so a
 * reload is not counted as a close.
 *
 * <p>Not an activity: the inactivity deadline does not move. Not the entry check either: the route
 * is exempt from it, so this report can never establish a session, extend one, or clear its own
 * mark. A session that is unknown, ended, expired or not this token's is left alone and the
 * caller still gets success, because the browser cannot act on the answer.
 */
@Service
public class PageHiddenService {

    private final CrmSessionRepository sessions;
    private final SessionPolicy policy;
    private final Clock clock;

    public PageHiddenService(CrmSessionRepository sessions, SessionPolicy policy, Clock clock) {
        this.sessions = sessions;
        this.policy = policy;
        this.clock = clock;
    }

    /** @return whether a valid session was marked */
    @Transactional
    public boolean markPageHidden(SessionIdentity token) {
        Objects.requireNonNull(token, "token must not be null");
        // Microseconds, as TIMESTAMPTZ stores them, so the stored auth_time compares equal.
        Instant authenticatedAt = token.authenticatedAt().truncatedTo(ChronoUnit.MICROS);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return sessions.markPageHidden(token.originJti(), token.subject(), authenticatedAt, now,
                policy.inactivityCutoff(now), policy.absoluteCutoff(now)) == 1;
    }
}
