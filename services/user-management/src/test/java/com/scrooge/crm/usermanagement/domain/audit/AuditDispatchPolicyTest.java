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
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class AuditDispatchPolicyTest {

    private static final Instant NOW = Instant.parse("2026-09-12T01:00:00Z");

    @Nested
    class Configuration {

        @Test
        void nonPositiveSettingsAreRejected() {
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditDispatchPolicy(
                    0, 3, Duration.ofSeconds(30), Duration.ofMinutes(2)));
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditDispatchPolicy(
                    50, 0, Duration.ofSeconds(30), Duration.ofMinutes(2)));
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditDispatchPolicy(
                    50, 3, Duration.ZERO, Duration.ofMinutes(2)));
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditDispatchPolicy(
                    50, 3, Duration.ofSeconds(30), Duration.ofMinutes(-2)));
        }

        @Test
        void defaultsUseTheConfirmedThreeAttemptBudget() {
            assertThat(AuditDispatchPolicy.defaults().maxAttempts())
                    .isEqualTo(AuditDispatchPolicy.CONFIRMED_MAX_ATTEMPTS)
                    .isEqualTo(3);
        }
    }

    @Nested
    class AttemptBudget {

        private final AuditDispatchPolicy policy = AuditDispatchPolicy.defaults();

        @Test
        void theBudgetIsSpentExactlyAtTheThirdAttempt() {
            // Boundary-exact: after attempts 1 and 2 a retry is still due; after the
            // third the record goes to a durable failed state awaiting redrive.
            assertThat(policy.permitsAnotherAttempt(0)).isTrue();
            assertThat(policy.permitsAnotherAttempt(1)).isTrue();
            assertThat(policy.permitsAnotherAttempt(2)).isTrue();
            assertThat(policy.permitsAnotherAttempt(3)).isFalse();
            assertThat(policy.permitsAnotherAttempt(4)).isFalse();
        }
    }

    @Nested
    class Backoff {

        private final AuditDispatchPolicy policy = AuditDispatchPolicy.defaults();

        @Test
        void backoffGrowsExponentiallyWithEachSpentAttempt() {
            assertThat(policy.nextAttemptAt(1, NOW)).isEqualTo(NOW.plus(Duration.ofSeconds(30)));
            assertThat(policy.nextAttemptAt(2, NOW)).isEqualTo(NOW.plus(Duration.ofSeconds(60)));
            assertThat(policy.nextAttemptAt(3, NOW)).isEqualTo(NOW.plus(Duration.ofSeconds(120)));
        }

        @Test
        void aZeroAttemptCountIsTreatedAsTheFirstInterval() {
            assertThat(policy.nextAttemptAt(0, NOW)).isEqualTo(NOW.plus(Duration.ofSeconds(30)));
        }
    }

    @Nested
    class StaleClaims {

        @Test
        void claimsOlderThanTheClaimTimeoutAreReclaimable() {
            AuditDispatchPolicy policy = new AuditDispatchPolicy(
                    50, 3, Duration.ofSeconds(30), Duration.ofMinutes(2));

            assertThat(policy.staleClaimCutoff(NOW)).isEqualTo(NOW.minus(Duration.ofMinutes(2)));
        }
    }
}
