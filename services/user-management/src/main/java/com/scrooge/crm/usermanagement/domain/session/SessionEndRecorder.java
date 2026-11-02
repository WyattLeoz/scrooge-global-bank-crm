package com.scrooge.crm.usermanagement.domain.session;

import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records every session's end exactly once, after the server knows it is over.
 *
 * <p>A session is over once its inactivity or absolute deadline has passed: nothing can extend it
 * after that, so the end is final however late this notices it. The record is dated at the true
 * end, not at the sweep, so a paused environment still gets the right times. Sessions that were
 * terminated are skipped: logout and the account-wide ends are audited by their own operations.
 *
 * <p>Nothing about the session itself changes. Status and {@code termination_reason} are left as
 * they are, so a previous release reads the rows unchanged; only {@code end_recorded_at} is set,
 * in the same transaction as the audit record.
 *
 * <p>Several tasks run this at once. Each batch is claimed with {@code FOR UPDATE SKIP LOCKED}, so
 * two recorders never take the same session, and the idempotency key
 * {@link AuditIdempotencyKey#forSessionEnd} makes a repeat converge on the first record anyway.
 */
@Service
public class SessionEndRecorder {

    public static final int BATCH_SIZE = 100;

    private final CrmSessionRepository sessions;
    private final AuditAppendService audit;
    private final SessionPolicy policy;
    private final Clock clock;

    public SessionEndRecorder(
            CrmSessionRepository sessions, AuditAppendService audit, SessionPolicy policy, Clock clock) {
        this.sessions = sessions;
        this.audit = audit;
        this.policy = policy;
        this.clock = clock;
    }

    /** Records one batch. @return how many session ends were recorded */
    @Transactional
    public int recordBatch() {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        List<CrmSession> ended = sessions.claimEndedUnrecorded(
                policy.inactivityCutoff(now), policy.absoluteCutoff(now), BATCH_SIZE);
        int recorded = 0;
        for (CrmSession session : ended) {
            if (policy.evaluate(session.status(), session.authenticatedAt(), session.lastActivityAt(), now)
                    .permitsAccess()) {
                continue;
            }
            End end = endOf(session);
            audit.appendOccurredAt(
                    AuditIdempotencyKey.forSessionEnd(session.id()),
                    AuditAction.SESSION_ENDED,
                    AuditOutcome.SUCCEEDED,
                    session.userId(),
                    session.userId(),
                    end.at(),
                    CorrelationId.fresh(),
                    end.reason().name(),
                    AuditPayload.empty());
            sessions.markEndRecorded(session.id(), now);
            recorded++;
        }
        return recorded;
    }

    /**
     * Why and when an expired session ended.
     *
     * <p>A page-hidden mark wins: it can only have been set while the session was valid, and any
     * request since would have cleared it, so it is the last thing that happened. Otherwise the
     * deadline that fell first.
     */
    End endOf(CrmSession session) {
        if (session.pageHiddenAt() != null) {
            return new End(SessionEndReason.PAGE_CLOSED, session.pageHiddenAt());
        }
        Instant absolute = policy.absoluteDeadline(session.authenticatedAt());
        Instant inactivity = session.lastActivityAt().plus(policy.inactivityTimeout());
        return absolute.isAfter(inactivity)
                ? new End(SessionEndReason.INACTIVITY_TIMEOUT, inactivity)
                : new End(SessionEndReason.ABSOLUTE_TIMEOUT, absolute);
    }

    record End(SessionEndReason reason, Instant at) {
    }
}
