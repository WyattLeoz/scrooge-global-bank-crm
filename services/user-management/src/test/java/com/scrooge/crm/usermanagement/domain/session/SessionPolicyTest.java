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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Deadline boundaries for the confirmed session lifetime policy.
 *
 * <p>No Spring context: the policy is a pure record, so every boundary can be hit
 * exactly rather than approximated with sleeps. That exactness is the point —
 * "expires after 30 minutes" has to mean something precise at 30:00.
 */
class SessionPolicyTest {

    private static final Instant SIGN_IN = Instant.parse("2026-09-10T09:00:00Z");

    private final SessionPolicy policy = SessionPolicy.defaults();

    @Nested
    class InactivityDeadline {

        @Test
        void sessionIsValidJustBeforeTheInactivityDeadline() {
            Instant lastActivity = SIGN_IN;
            Instant now = lastActivity.plus(Duration.ofMinutes(30)).minusMillis(1);

            assertThat(policy.evaluate(SessionStatus.ACTIVE, SIGN_IN, lastActivity, now))
                    .isEqualTo(SessionValidity.VALID);
        }

        @Test
        void sessionIsExpiredExactlyAtTheInactivityDeadline() {
            Instant lastActivity = SIGN_IN;
            Instant now = lastActivity.plus(Duration.ofMinutes(30));

            assertThat(policy.evaluate(SessionStatus.ACTIVE, SIGN_IN, lastActivity, now))
                    .isEqualTo(SessionValidity.EXPIRED_INACTIVITY);
        }

        @Test
        void qualifyingActivityResetsTheInactivityWindow() {
            Instant lastActivity = SIGN_IN.plus(Duration.ofMinutes(25));
            Instant now = SIGN_IN.plus(Duration.ofMinutes(50));

            assertThat(policy.evaluate(SessionStatus.ACTIVE, SIGN_IN, lastActivity, now))
                    .isEqualTo(SessionValidity.VALID);
        }
    }

    @Nested
    class AbsoluteDeadline {

        @Test
        void sessionIsValidJustBeforeTheAbsoluteDeadline() {
            Instant now = SIGN_IN.plus(Duration.ofHours(8)).minusMillis(1);
            Instant lastActivity = now.minusSeconds(1);

            assertThat(policy.evaluate(SessionStatus.ACTIVE, SIGN_IN, lastActivity, now))
                    .isEqualTo(SessionValidity.VALID);
        }

        @Test
        void sessionIsExpiredExactlyAtTheAbsoluteDeadline() {
            Instant now = SIGN_IN.plus(Duration.ofHours(8));
            Instant lastActivity = now.minusSeconds(1);

            assertThat(policy.evaluate(SessionStatus.ACTIVE, SIGN_IN, lastActivity, now))
                    .isEqualTo(SessionValidity.EXPIRED_ABSOLUTE);
        }

        @Test
        void continuousActivityCannotExtendPastTheAbsoluteDeadline() {
            // Active one second ago, so the inactivity window is nowhere near
            // expiry. The ceiling must still bind.
            Instant now = SIGN_IN.plus(Duration.ofHours(9));
            Instant lastActivity = now.minusSeconds(1);

            assertThat(policy.evaluate(SessionStatus.ACTIVE, SIGN_IN, lastActivity, now))
                    .isEqualTo(SessionValidity.EXPIRED_ABSOLUTE);
        }

        @Test
        void absoluteExpiryIsReportedWhenBothDeadlinesHavePassed() {
            Instant now = SIGN_IN.plus(Duration.ofHours(10));

            assertThat(policy.evaluate(SessionStatus.ACTIVE, SIGN_IN, SIGN_IN, now))
                    .isEqualTo(SessionValidity.EXPIRED_ABSOLUTE);
        }
    }

    @Nested
    class Termination {

        @Test
        void terminatedSessionIsInvalidEvenWithinBothDeadlines() {
            Instant now = SIGN_IN.plusSeconds(60);

            assertThat(policy.evaluate(SessionStatus.TERMINATED, SIGN_IN, now, now))
                    .isEqualTo(SessionValidity.TERMINATED);
        }
    }

    @Nested
    class QualifyingActivity {

        @Test
        void activityRequiresBothAnEligibleEndpointAndTheUserInitiatedSignal() {
            assertThat(policy.qualifiesAsActivity(new SessionActivity(true, true))).isTrue();
        }

        @Test
        void anEligibleEndpointAloneDoesNotCountAsActivity() {
            // A background poller hitting a qualifying read endpoint must not
            // keep the session alive.
            assertThat(policy.qualifiesAsActivity(new SessionActivity(true, false))).isFalse();
        }

        @Test
        void theUserInitiatedSignalAloneDoesNotCountAsActivity() {
            // A client that sets the header against an ineligible endpoint
            // gains nothing; the server classification is authoritative.
            assertThat(policy.qualifiesAsActivity(new SessionActivity(false, true))).isFalse();
        }

        @Test
        void neitherConditionMeansNoActivity() {
            assertThat(policy.qualifiesAsActivity(new SessionActivity(false, false))).isFalse();
        }
    }

    /**
     * The cutoffs feed the database predicate that guards the activity update, so they must
     * agree with {@link SessionPolicy#evaluate} at the exact instant, not approximately.
     */
    @Nested
    class Cutoffs {

        @Test
        void activityExactlyAtTheInactivityCutoffIsExpiredAndOneInstantLaterIsValid() {
            Instant now = SIGN_IN.plus(Duration.ofMinutes(30));
            Instant cutoff = policy.inactivityCutoff(now);

            assertThat(cutoff).isEqualTo(SIGN_IN);
            assertThat(policy.evaluate(SessionStatus.ACTIVE, SIGN_IN, cutoff, now))
                    .isEqualTo(SessionValidity.EXPIRED_INACTIVITY);
            assertThat(policy.evaluate(SessionStatus.ACTIVE, SIGN_IN, cutoff.plusNanos(1), now))
                    .isEqualTo(SessionValidity.VALID);
        }

        @Test
        void authenticationExactlyAtTheAbsoluteCutoffIsExpiredAndOneInstantLaterIsValid() {
            Instant now = SIGN_IN.plus(Duration.ofHours(8));
            Instant cutoff = policy.absoluteCutoff(now);

            assertThat(cutoff).isEqualTo(SIGN_IN);
            assertThat(policy.evaluate(SessionStatus.ACTIVE, cutoff, now.minusSeconds(1), now))
                    .isEqualTo(SessionValidity.EXPIRED_ABSOLUTE);
            assertThat(policy.evaluate(SessionStatus.ACTIVE, cutoff.plusNanos(1), now.minusSeconds(1), now))
                    .isEqualTo(SessionValidity.VALID);
        }
    }

    @Nested
    class Configuration {

        @Test
        void defaultsAreThirtyMinutesInactivityAndEightHoursAbsolute() {
            assertThat(policy.inactivityTimeout()).isEqualTo(Duration.ofMinutes(30));
            assertThat(policy.absoluteTimeout()).isEqualTo(Duration.ofHours(8));
        }

        @Test
        void inactivityTimeoutExceedingTheAbsoluteTimeoutIsRejected() {
            // Such a policy could never expire a session for inactivity, which
            // would silently drop half the requirement.
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new SessionPolicy(Duration.ofHours(9), Duration.ofHours(8)));
        }

        @Test
        void nonPositiveTimeoutsAreRejected() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new SessionPolicy(Duration.ZERO, Duration.ofHours(8)));
        }
    }
}
