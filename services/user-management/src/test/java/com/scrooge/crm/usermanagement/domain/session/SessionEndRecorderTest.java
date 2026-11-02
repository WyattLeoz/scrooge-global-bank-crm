package com.scrooge.crm.usermanagement.domain.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Which reason and time each ended session is recorded with.
 *
 * <p><b>The repository and append service are Mockito mocks.</b> The claim's predicate, skip-locked
 * claiming and exactly-once recording are proven against PostgreSQL in {@code SessionEndRecordingIT}.
 */
class SessionEndRecorderTest {

    private static final Instant NOW = Instant.parse("2026-11-02T12:00:00Z");
    private static final SessionPolicy POLICY = SessionPolicy.defaults();

    private final CrmSessionRepository sessions = mock(CrmSessionRepository.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final SessionEndRecorder recorder =
            new SessionEndRecorder(sessions, audit, POLICY, Clock.fixed(NOW, ZoneOffset.UTC));

    private static CrmSession session(Instant authenticatedAt, Instant lastActivityAt, Instant pageHiddenAt) {
        CrmSession session = CrmSession.open(UUID.randomUUID(), UUID.randomUUID(),
                new SessionIdentity("subject", "family-" + UUID.randomUUID(), authenticatedAt), authenticatedAt);
        ReflectionTestUtils.setField(session, "lastActivityAt", lastActivityAt);
        ReflectionTestUtils.setField(session, "pageHiddenAt", pageHiddenAt);
        return session;
    }

    private void claims(CrmSession... claimed) {
        when(sessions.claimEndedUnrecorded(any(), any(), anyInt())).thenReturn(List.of(claimed));
    }

    private void verifyRecorded(CrmSession session, String reason, Instant at) {
        verify(audit).appendOccurredAt(
                eq(AuditIdempotencyKey.forSessionEnd(session.id())),
                eq(AuditAction.SESSION_ENDED),
                eq(AuditOutcome.SUCCEEDED),
                eq(session.userId()),
                eq(session.userId()),
                eq(at),
                any(CorrelationId.class),
                eq(reason),
                eq(AuditPayload.empty()));
        verify(sessions).markEndRecorded(session.id(), NOW);
    }

    @Test
    void claimsWithThePolicysInclusiveCutoffsInBatchesOfOneHundred() {
        claims();

        assertThat(recorder.recordBatch()).isZero();

        verify(sessions).claimEndedUnrecorded(NOW.minus(Duration.ofMinutes(30)), NOW.minus(Duration.ofHours(8)), 100);
    }

    @Test
    void anIdleSessionEndsAtItsLastActivityPlusTheInactivityWindow() {
        Instant lastActivity = NOW.minus(Duration.ofHours(2));
        CrmSession idle = session(NOW.minus(Duration.ofHours(3)), lastActivity, null);
        claims(idle);

        assertThat(recorder.recordBatch()).isEqualTo(1);

        verifyRecorded(idle, "INACTIVITY_TIMEOUT", lastActivity.plus(Duration.ofMinutes(30)));
    }

    @Test
    void aSessionThatRanOutOfLifetimeFirstEndsAtItsAbsoluteDeadline() {
        Instant authenticated = NOW.minus(Duration.ofHours(9));
        // Active until 7h50m in: the absolute deadline at 8h comes before the inactivity one at 8h20m.
        CrmSession longLived = session(authenticated, authenticated.plus(Duration.ofMinutes(470)), null);
        claims(longLived);

        recorder.recordBatch();

        verifyRecorded(longLived, "ABSOLUTE_TIMEOUT", authenticated.plus(Duration.ofHours(8)));
    }

    @Test
    void theDeadlinesMeetingExactlyCountsAsTheAbsoluteOne() {
        Instant authenticated = NOW.minus(Duration.ofHours(9));
        CrmSession session = session(authenticated, authenticated.plus(Duration.ofMinutes(450)), null);
        claims(session);

        recorder.recordBatch();

        verifyRecorded(session, "ABSOLUTE_TIMEOUT", authenticated.plus(Duration.ofHours(8)));
    }

    @Test
    void aClosedPageEndsTheSessionAtTheCloseNotAtTheDeadline() {
        Instant lastActivity = NOW.minus(Duration.ofHours(1));
        Instant closed = lastActivity.plusSeconds(20);
        CrmSession closedTab = session(NOW.minus(Duration.ofHours(2)), lastActivity, closed);
        claims(closedTab);

        recorder.recordBatch();

        verifyRecorded(closedTab, "PAGE_CLOSED", closed);
    }

    @Test
    void aSessionThatIsStillValidIsLeftAlone() {
        CrmSession live = session(NOW.minus(Duration.ofHours(1)), NOW.minusSeconds(60), null);
        claims(live);

        assertThat(recorder.recordBatch()).isZero();

        verify(audit, never()).appendOccurredAt(any(), any(), any(), any(), any(), any(), any(), any(String.class), any());
        verify(sessions, never()).markEndRecorded(any(), any());
    }
}
