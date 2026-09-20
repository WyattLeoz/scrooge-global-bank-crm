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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Unit coverage for the appending rules that do not need a database.
 *
 * <p><b>The repository is a Mockito mock.</b> Nothing here is evidence of uniqueness,
 * rollback or transaction propagation: {@code @Transactional} is inert on a
 * hand-constructed instance because there is no proxy, so
 * {@link org.springframework.transaction.annotation.Propagation#MANDATORY} does not fire
 * and no constraint is enforced. Those guarantees are proven in
 * {@code AuditAppendIT} against real PostgreSQL.
 *
 * <p>What this class does prove is the part that is pure decision-making: what gets
 * stamped onto a new record, and exactly which differences between a first attempt and a
 * replay count as the same operation.
 */
class AuditAppendServiceTest {

    private static final Instant OCCURRED_AT = Instant.parse("2026-09-12T01:00:00Z");
    private static final Instant LATER = Instant.parse("2026-09-12T01:05:00Z");
    private static final UUID ACTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TARGET_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID OTHER_TARGET_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final CorrelationId CORRELATION = new CorrelationId("req-1");
    private static final AuditIdempotencyKey KEY =
            AuditIdempotencyKey.forRequest(AuditAction.USER_ROLE_CHANGED, "request-1");

    private final AuditOutboxRepository outbox = mock(AuditOutboxRepository.class);

    private AuditAppendService serviceAt(Instant now) {
        // The repository merges on save, so the real one returns a managed copy rather than
        // the argument. Echoing the argument keeps the mock honest about that contract; an
        // unstubbed mock would return null and hide it.
        when(outbox.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        return new AuditAppendService(outbox, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static AuditPayload roleChange() {
        return AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.ROLE, "AGENT", "ADMIN")));
    }

    /** The record a first attempt would have committed, for the replay cases. */
    private static AuditOutbox committed(AuditOutcome outcome, UUID targetUserId, AuditPayload payload) {
        AuditEvent event = AuditEvent.of(UUID.randomUUID(), AuditAction.USER_ROLE_CHANGED, outcome,
                ACTOR_ID, targetUserId, OCCURRED_AT, CORRELATION, payload);
        return AuditOutbox.pending(event, KEY, OCCURRED_AT);
    }

    private static AuditOutbox committed() {
        return committed(AuditOutcome.SUCCEEDED, TARGET_ID, roleChange());
    }

    @Nested
    class FirstAppend {

        @Test
        void aNewRecordIsPendingAndStampedFromTheInjectedClock() {
            AuditOutbox appended = serviceAt(OCCURRED_AT).append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, roleChange());

            assertThat(appended.status()).isEqualTo(AuditOutboxStatus.PENDING);
            assertThat(appended.occurredAt()).isEqualTo(OCCURRED_AT);
            assertThat(appended.createdAt()).isEqualTo(OCCURRED_AT);
            assertThat(appended.attemptCount()).isZero();
            assertThat(appended.redriveCount()).isZero();
            assertThat(appended.deliveredAt()).isNull();
            assertThat(appended.failedAt()).isNull();
            assertThat(appended.claimedBy()).isNull();
        }

        @Test
        void aNewRecordCarriesTheKeyActorTargetAndSanitizedPayload() {
            AuditOutbox appended = serviceAt(OCCURRED_AT).append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, roleChange());

            assertThat(appended.idempotencyKey()).isEqualTo(KEY.value());
            assertThat(appended.action()).isEqualTo(AuditAction.USER_ROLE_CHANGED);
            assertThat(appended.outcome()).isEqualTo(AuditOutcome.SUCCEEDED);
            assertThat(appended.actorUserId()).isEqualTo(ACTOR_ID);
            assertThat(appended.targetUserId()).isEqualTo(TARGET_ID);
            assertThat(appended.correlationId()).isEqualTo(CORRELATION.value());
            assertThat(appended.asEvent().payload()).isEqualTo(roleChange());
        }

        @Test
        void aNewRecordMintsAFreshEventIdAndCarriesItsContentDigest() {
            AuditAppendService service = serviceAt(OCCURRED_AT);

            AuditOutbox first = service.append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, roleChange());
            AuditOutbox second = service.append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, roleChange());

            assertThat(first.eventId()).isNotEqualTo(second.eventId());
            assertThat(first.contentDigest())
                    .hasSize(AuditEvent.DIGEST_LENGTH)
                    // The digest excludes the event ID, so two events differing only in
                    // identifier fingerprint alike. That is what lets the final store tell an
                    // identical retry from a conflicting replacement.
                    .isEqualTo(second.contentDigest());
        }

        @Test
        void aNewRecordIsDispatchableFromItsOccurrenceTime() {
            AuditOutbox appended = serviceAt(OCCURRED_AT).append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, roleChange());

            assertThat(appended.nextAttemptAt()).isEqualTo(appended.occurredAt());
        }

        @Test
        void theStampedOccurrenceTimeIsTruncatedToMicroseconds() {
            Instant withNanos = Instant.parse("2026-09-12T01:00:00.123456789Z");

            AuditOutbox appended = serviceAt(withNanos).append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, roleChange());

            // TIMESTAMPTZ holds microseconds. An untruncated nanosecond would be dropped on
            // write, and the digest recomputed from the reloaded row would then differ from
            // the stored one, making an honest retry look like a conflict.
            assertThat(appended.occurredAt()).isEqualTo(withNanos.truncatedTo(ChronoUnit.MICROS));
            assertThat(appended.occurredAt()).isNotEqualTo(withNanos);
        }

        @Test
        void anEmptyPayloadIsAppendedBecauseNoOpDetectionBelongsToTheCaller() {
            AuditIdempotencyKey loginKey = AuditIdempotencyKey.forSession(
                    AuditAction.LOGIN_SUCCEEDED, new SessionIdentity("subject-1", "jti-1", OCCURRED_AT));

            AuditOutbox appended = serviceAt(OCCURRED_AT).append(loginKey, AuditAction.LOGIN_SUCCEEDED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, ACTOR_ID, CORRELATION, AuditPayload.empty());

            // Login, logout, password change and MFA recovery are occurrence events with no
            // field diff. Refusing an empty payload here would silently stop auditing them.
            assertThat(appended.asEvent().payload().isEmpty()).isTrue();
        }

        @Test
        void anEventDatedByWhatHappenedKeepsThatTimeButIsCreatedByTheClock() {
            Instant authTime = OCCURRED_AT.minusSeconds(90);
            AuditIdempotencyKey loginKey = AuditIdempotencyKey.forSession(
                    AuditAction.LOGIN_SUCCEEDED, new SessionIdentity("subject-1", "jti-2", authTime));

            AuditOutbox appended = serviceAt(LATER).appendOccurredAt(loginKey, AuditAction.LOGIN_SUCCEEDED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, ACTOR_ID, authTime, CORRELATION, AuditPayload.empty());

            // A CRM login is dated at the token's auth_time, not when the session was established.
            assertThat(appended.occurredAt()).isEqualTo(authTime);
            assertThat(appended.createdAt()).isEqualTo(LATER);
            assertThat(appended.nextAttemptAt()).isEqualTo(authTime);
        }
    }

    @Nested
    class MatchingRetry {

        @Test
        void aMatchingRetryReturnsTheExistingRecordAndInsertsNothing() {
            AuditOutbox recorded = committed();
            when(outbox.findByIdempotencyKey(KEY.value())).thenReturn(Optional.of(recorded));

            AuditOutbox returned = serviceAt(LATER).append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, roleChange());

            assertThat(returned).isSameAs(recorded);
            verify(outbox, never()).saveAndFlush(any());
        }

        @Test
        void aMatchingRetryKeepsTheStoredEventIdAndOccurrenceTime() {
            AuditOutbox recorded = committed();
            when(outbox.findByIdempotencyKey(KEY.value())).thenReturn(Optional.of(recorded));

            AuditOutbox returned = serviceAt(LATER).append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, roleChange());

            // The final audit store keys on the event ID, so a replay must converge on the
            // one already recorded rather than mint a second identifier for one operation.
            assertThat(returned.eventId()).isEqualTo(recorded.eventId());
            assertThat(returned.occurredAt()).isEqualTo(OCCURRED_AT);
        }

        @Test
        void aRetryAtALaterInstantWithAFreshCorrelationIdStillMatches() {
            AuditOutbox recorded = committed();
            when(outbox.findByIdempotencyKey(KEY.value())).thenReturn(Optional.of(recorded));

            // Both values are per-attempt and both are folded into the digest, so comparing
            // the stored digest directly would refuse every honest replay. This is the case
            // that pins the substitution.
            AuditOutbox returned = serviceAt(LATER).append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, new CorrelationId("req-2"), roleChange());

            assertThat(returned).isSameAs(recorded);
        }

        @Test
        void aRetryWhoseChangeSetWasAssembledInADifferentOrderStillMatches() {
            AuditPayload assembledOneWay = AuditPayload.of(AuditChangeSet.of(
                    AuditChange.set(AuditField.FIRST_NAME, "Ada"),
                    new AuditChange(AuditField.ROLE, "AGENT", "ADMIN")));
            AuditPayload assembledTheOther = AuditPayload.of(AuditChangeSet.of(
                    new AuditChange(AuditField.ROLE, "AGENT", "ADMIN"),
                    AuditChange.set(AuditField.FIRST_NAME, "Ada")));
            when(outbox.findByIdempotencyKey(KEY.value()))
                    .thenReturn(Optional.of(committed(AuditOutcome.SUCCEEDED, TARGET_ID, assembledOneWay)));

            AuditOutbox returned = serviceAt(LATER).append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, assembledTheOther);

            // AuditChangeSet iterates in AuditField declaration order, so equal sets render
            // byte-identically whatever order they were built in. The digest comparison rests
            // on that.
            assertThat(returned.eventId()).isNotNull();
        }
    }

    @Nested
    class ConflictingReplacement {

        @Test
        void aRetryWithADifferentTargetIsRejected() {
            when(outbox.findByIdempotencyKey(KEY.value())).thenReturn(Optional.of(committed()));
            AuditAppendService service = serviceAt(LATER);

            assertThatThrownBy(() -> service.append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, OTHER_TARGET_ID, CORRELATION, roleChange()))
                    .isInstanceOf(AuditAppendConflictException.class);
        }

        @Test
        void aRetryWithADifferentOutcomeIsRejected() {
            when(outbox.findByIdempotencyKey(KEY.value())).thenReturn(Optional.of(committed()));
            AuditAppendService service = serviceAt(LATER);

            assertThatThrownBy(() -> service.append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.FAILED, ACTOR_ID, TARGET_ID, CORRELATION, roleChange()))
                    .isInstanceOf(AuditAppendConflictException.class);
        }

        @Test
        void aRetryWithADifferentPayloadIsRejected() {
            when(outbox.findByIdempotencyKey(KEY.value())).thenReturn(Optional.of(committed()));
            AuditPayload demotion = AuditPayload.of(
                    AuditChangeSet.of(new AuditChange(AuditField.ROLE, "ADMIN", "AGENT")));
            AuditAppendService service = serviceAt(LATER);

            assertThatThrownBy(() -> service.append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, demotion))
                    .isInstanceOf(AuditAppendConflictException.class);
        }

        @Test
        void aRejectedRetryInsertsNothing() {
            when(outbox.findByIdempotencyKey(KEY.value())).thenReturn(Optional.of(committed()));
            AuditAppendService service = serviceAt(LATER);

            assertThatThrownBy(() -> service.append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, OTHER_TARGET_ID, CORRELATION, roleChange()))
                    .isInstanceOf(AuditAppendConflictException.class);

            verify(outbox, never()).saveAndFlush(any());
        }

        @Test
        void theConflictNamesTheExistingEventAndNeitherThePayloadNorTheIdempotencyKey() {
            AuditOutbox recorded = committed();
            when(outbox.findByIdempotencyKey(KEY.value())).thenReturn(Optional.of(recorded));
            AuditAppendService service = serviceAt(LATER);

            Throwable thrown = catchThrowable(() -> service.append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, OTHER_TARGET_ID, CORRELATION, roleChange()));

            assertThat(thrown).isInstanceOf(AuditAppendConflictException.class);
            assertThat(((AuditAppendConflictException) thrown).existingEventId())
                    .isEqualTo(recorded.eventId());
            // The 409 handler logs this exception, so the message must carry neither audit
            // content nor a key that folds a session identifier.
            assertThat(thrown.getMessage())
                    .contains(recorded.eventId().toString())
                    .doesNotContain(roleChange().json())
                    .doesNotContain(KEY.value());
        }
    }

    @Nested
    class Boundaries {

        @Test
        void appendWithoutBusinessChangeRejectsASucceededOutcome() {
            AuditAppendService service = serviceAt(OCCURRED_AT);

            // A succeeded outcome has a committing business transaction to join. Committing
            // its audit record separately would let the audit row outlive a rolled-back change.
            assertThatThrownBy(() -> service.appendWithoutBusinessChange(KEY,
                    AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID,
                    CORRELATION, roleChange()))
                    .isInstanceOf(IllegalArgumentException.class);

            verify(outbox, never()).saveAndFlush(any());
        }

        @Test
        void appendWithoutBusinessChangeAcceptsADeniedOutcome() {
            AuditOutbox appended = serviceAt(OCCURRED_AT).appendWithoutBusinessChange(KEY,
                    AuditAction.USER_ROLE_CHANGED, AuditOutcome.DENIED, ACTOR_ID, TARGET_ID, CORRELATION,
                    AuditPayload.of(AuditChangeSet.of(AuditChange.set(
                            AuditField.DENIAL_REASON, AuditDenialReason.NOT_PERMITTED.name()))));

            assertThat(appended.outcome()).isEqualTo(AuditOutcome.DENIED);
            assertThat(appended.status()).isEqualTo(AuditOutboxStatus.PENDING);
        }

        @Test
        void appendAcceptsAFailedOutcomeBecauseACommittedChangeCanRecordOne() {
            // A rejected email change marks the request failed while still committing the
            // release of its unverified reservation, so the guard here is one-sided.
            AuditOutbox appended = serviceAt(OCCURRED_AT).append(KEY, AuditAction.USER_EMAIL_CHANGE_REQUESTED,
                    AuditOutcome.FAILED, ACTOR_ID, TARGET_ID, CORRELATION, AuditPayload.empty());

            assertThat(appended.outcome()).isEqualTo(AuditOutcome.FAILED);
        }

        @Test
        void appendRejectsAMissingIdempotencyKey() {
            AuditAppendService service = serviceAt(OCCURRED_AT);

            assertThatThrownBy(() -> service.append(null, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, CORRELATION, roleChange()))
                    .isInstanceOf(NullPointerException.class);
        }

        @Test
        void appendRejectsAMissingCorrelationId() {
            AuditAppendService service = serviceAt(OCCURRED_AT);

            assertThatThrownBy(() -> service.append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, null, roleChange()))
                    .isInstanceOf(NullPointerException.class);
        }

        @Test
        void aSystemOriginatedEventMayHaveNoActorAndNoTarget() {
            AuditOutbox appended = serviceAt(OCCURRED_AT).append(KEY, AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, null, null, CORRELATION, roleChange());

            assertThat(appended.actorUserId()).isNull();
            assertThat(appended.targetUserId()).isNull();
        }
    }
}
