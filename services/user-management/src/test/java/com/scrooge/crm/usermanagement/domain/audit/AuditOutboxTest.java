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

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class AuditOutboxTest {

    private static final Instant OCCURRED_AT = Instant.parse("2026-09-12T01:00:00Z");
    private static final Instant NOW = Instant.parse("2026-09-12T01:00:05Z");
    private static final UUID ACTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TARGET_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final AuditDispatchPolicy POLICY = AuditDispatchPolicy.defaults();

    private static AuditEvent event() {
        return AuditEvent.of(UUID.randomUUID(), AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, new CorrelationId("req-1"),
                AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.ROLE, "AGENT", "ADMIN"))));
    }

    private static AuditOutbox pending() {
        AuditEvent event = event();
        return AuditOutbox.pending(event, AuditIdempotencyKey.forRequest(event.action(), "request-" + event.eventId()), NOW);
    }

    private static AuditOutbox claimed() {
        AuditOutbox outbox = pending();
        outbox.claim("dispatcher-1", NOW);
        return outbox;
    }

    @Nested
    class Creation {

        @Test
        void aNewRecordIsImmediatelyDispatchableWithNoAttemptsSpent() {
            AuditOutbox outbox = pending();

            assertThat(outbox.status()).isEqualTo(AuditOutboxStatus.PENDING);
            assertThat(outbox.attemptCount()).isZero();
            assertThat(outbox.redriveCount()).isZero();
            assertThat(outbox.nextAttemptAt()).isEqualTo(OCCURRED_AT);
            assertThat(outbox.createdAt()).isEqualTo(NOW);
            assertThat(outbox.deliveredAt()).isNull();
            assertThat(outbox.failedAt()).isNull();
            assertThat(outbox.claimedAt()).isNull();
            assertThat(outbox.claimedBy()).isNull();
            assertThat(outbox.lastError()).isNull();
        }

        @Test
        void theEventRoundTripsThroughTheRow() {
            AuditEvent original = event();
            AuditOutbox outbox = AuditOutbox.pending(
                    original, AuditIdempotencyKey.forRequest(original.action(), "request-" + original.eventId()), NOW);

            assertThat(outbox.asEvent()).isEqualTo(original);
        }

        @Test
        void theDigestIsStoredRatherThanRecomputedOnRead() {
            // The payload lives in a jsonb column, which reorders keys and re-renders
            // separators, so a recomputed digest would not survive a round trip.
            AuditEvent original = event();
            AuditOutbox outbox = AuditOutbox.pending(
                    original, AuditIdempotencyKey.forRequest(original.action(), "request-" + original.eventId()), NOW);

            assertThat(outbox.contentDigest()).isEqualTo(original.contentDigest());
            assertThat(outbox.asEvent().contentDigest()).isEqualTo(original.contentDigest());
        }
    }

    @Nested
    class Claiming {

        @Test
        void claimingTakesOwnershipAndSpendsAnAttempt() {
            AuditOutbox outbox = pending();

            outbox.claim("dispatcher-1", NOW);

            assertThat(outbox.status()).isEqualTo(AuditOutboxStatus.CLAIMED);
            assertThat(outbox.claimedAt()).isEqualTo(NOW);
            assertThat(outbox.claimedBy()).isEqualTo("dispatcher-1");
            // Counted at claim, not settlement, so a dispatcher that dies mid-delivery
            // has still spent an attempt and a poison record cannot loop forever.
            assertThat(outbox.attemptCount()).isEqualTo(1);
        }

        @Test
        void aStaleClaimCanBeReclaimed() {
            // How a crash between delivery and settlement recovers.
            AuditOutbox outbox = claimed();

            outbox.claim("dispatcher-2", NOW.plus(Duration.ofMinutes(5)));

            assertThat(outbox.claimedBy()).isEqualTo("dispatcher-2");
            assertThat(outbox.attemptCount()).isEqualTo(2);
        }

        @Test
        void aDeliveredRecordCannotBeClaimed() {
            AuditOutbox outbox = claimed();
            outbox.markDelivered(NOW);

            assertThatThrownBy(() -> outbox.claim("dispatcher-2", NOW))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("DELIVERED");
        }

        @Test
        void aFailedRecordCannotBeClaimedWithoutARedrive() {
            AuditOutbox outbox = exhausted();

            assertThatThrownBy(() -> outbox.claim("dispatcher-2", NOW))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("FAILED");
        }

        @Test
        void aBlankOrOverlongClaimTokenIsRejected() {
            AuditOutbox outbox = pending();

            assertThatThrownBy(() -> outbox.claim(" ", NOW)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> outbox.claim("x".repeat(65), NOW))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class Delivery {

        @Test
        void deliveryRecordsTheTimeAndReleasesTheClaim() {
            AuditOutbox outbox = claimed();

            outbox.markDelivered(NOW.plusSeconds(1));

            assertThat(outbox.status()).isEqualTo(AuditOutboxStatus.DELIVERED);
            assertThat(outbox.deliveredAt()).isEqualTo(NOW.plusSeconds(1));
            assertThat(outbox.claimedAt()).isNull();
            assertThat(outbox.claimedBy()).isNull();
            assertThat(outbox.lastError()).isNull();
        }

        @Test
        void onlyAClaimedRecordCanBeDelivered() {
            AuditOutbox outbox = pending();

            assertThatThrownBy(() -> outbox.markDelivered(NOW))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("PENDING");
        }
    }

    @Nested
    class AttemptBudget {

        @Test
        void theFirstTwoFailuresReturnTheRecordToPendingWithBackoff() {
            AuditOutbox outbox = pending();

            outbox.claim("dispatcher-1", NOW);
            outbox.afterFailedAttempt(POLICY, "UNAVAILABLE", NOW);
            assertThat(outbox.status()).isEqualTo(AuditOutboxStatus.PENDING);
            assertThat(outbox.attemptCount()).isEqualTo(1);
            assertThat(outbox.nextAttemptAt()).isEqualTo(NOW.plus(Duration.ofSeconds(30)));
            assertThat(outbox.failedAt()).isNull();

            outbox.claim("dispatcher-1", NOW);
            outbox.afterFailedAttempt(POLICY, "UNAVAILABLE", NOW);
            assertThat(outbox.status()).isEqualTo(AuditOutboxStatus.PENDING);
            assertThat(outbox.attemptCount()).isEqualTo(2);
            assertThat(outbox.nextAttemptAt()).isEqualTo(NOW.plus(Duration.ofSeconds(60)));
            assertThat(outbox.failedAt()).isNull();
        }

        @Test
        void theThirdFailureExhaustsTheBudgetAndRetainsTheRecordAsFailed() {
            // The confirmed rule: retry three times, then retain durably in a failed
            // state for an authenticated redrive. Never discard, never mark delivered.
            AuditOutbox outbox = exhausted();

            assertThat(outbox.status()).isEqualTo(AuditOutboxStatus.FAILED);
            assertThat(outbox.attemptCount()).isEqualTo(3);
            assertThat(outbox.failedAt()).isEqualTo(NOW);
            assertThat(outbox.deliveredAt()).isNull();
            assertThat(outbox.lastError()).isEqualTo("UNAVAILABLE");
            assertThat(outbox.isAwaitingRedrive()).isTrue();
            assertThat(outbox.claimedAt()).isNull();
        }

        @Test
        void anOverlongFailureDetailIsTruncatedToTheColumnWidth() {
            AuditOutbox outbox = claimed();

            outbox.afterFailedAttempt(POLICY, "x".repeat(900), NOW);

            assertThat(outbox.lastError()).hasSize(AuditOutbox.MAX_LAST_ERROR_LENGTH);
        }

        @Test
        void onlyAClaimedRecordCanRecordAFailedAttempt() {
            AuditOutbox outbox = pending();

            assertThatThrownBy(() -> outbox.afterFailedAttempt(POLICY, "UNAVAILABLE", NOW))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Nested
    class Conflict {

        @Test
        void aConflictingFinalRecordFailsImmediatelyWithoutSpendingTheBudget() {
            // Retrying cannot help when a different event already holds this event ID,
            // and overwriting is the one thing an audit store must never permit.
            AuditOutbox outbox = claimed();

            outbox.markConflicted("CONFLICTED", NOW);

            assertThat(outbox.status()).isEqualTo(AuditOutboxStatus.FAILED);
            assertThat(outbox.attemptCount()).isEqualTo(1);
            assertThat(outbox.failedAt()).isEqualTo(NOW);
            assertThat(outbox.deliveredAt()).isNull();
            assertThat(outbox.isAwaitingRedrive()).isTrue();
        }
    }

    @Nested
    class Redrive {

        @Test
        void redriveResetsTheBudgetButNeverTheEvent() {
            AuditOutbox outbox = exhausted();
            UUID eventId = outbox.eventId();
            String idempotencyKey = outbox.idempotencyKey();
            Instant occurredAt = outbox.occurredAt();
            AuditEvent before = outbox.asEvent();

            Instant redrivenAt = NOW.plus(Duration.ofHours(1));
            assertThat(outbox.reopenForRedrive(redrivenAt)).isTrue();

            assertThat(outbox.status()).isEqualTo(AuditOutboxStatus.PENDING);
            assertThat(outbox.attemptCount()).isZero();
            assertThat(outbox.nextAttemptAt()).isEqualTo(redrivenAt);
            assertThat(outbox.failedAt()).isNull();
            assertThat(outbox.lastError()).isNull();
            assertThat(outbox.redriveCount()).isEqualTo(1);

            // A redrive redelivers the same event; it never creates a new one, which is
            // what makes redelivery converge on one final record.
            assertThat(outbox.eventId()).isEqualTo(eventId);
            assertThat(outbox.idempotencyKey()).isEqualTo(idempotencyKey);
            assertThat(outbox.occurredAt()).isEqualTo(occurredAt);
            assertThat(outbox.asEvent()).isEqualTo(before);
        }

        @Test
        void redrivingAnythingOtherThanAFailedRecordIsANoOp() {
            AuditOutbox delivered = claimed();
            delivered.markDelivered(NOW);
            assertThat(delivered.reopenForRedrive(NOW)).isFalse();
            assertThat(delivered.status()).isEqualTo(AuditOutboxStatus.DELIVERED);
            assertThat(delivered.redriveCount()).isZero();

            AuditOutbox stillPending = pending();
            assertThat(stillPending.reopenForRedrive(NOW)).isFalse();
            assertThat(stillPending.status()).isEqualTo(AuditOutboxStatus.PENDING);
            assertThat(stillPending.redriveCount()).isZero();
        }
    }

    private static AuditOutbox exhausted() {
        AuditOutbox outbox = pending();
        for (int attempt = 0; attempt < POLICY.maxAttempts(); attempt++) {
            outbox.claim("dispatcher-1", NOW);
            outbox.afterFailedAttempt(POLICY, "UNAVAILABLE", NOW);
        }
        return outbox;
    }
}
