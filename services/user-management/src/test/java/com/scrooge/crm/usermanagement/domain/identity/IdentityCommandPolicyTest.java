package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class IdentityCommandPolicyTest {

    private static final Instant NOW = Instant.parse("2026-09-15T02:00:00Z");
    private static final IdentityCommandPolicy POLICY = new IdentityCommandPolicy(
            10, Duration.ofSeconds(30), Duration.ofMinutes(15), 5, Duration.ofMinutes(2));

    @Test
    void backoffDoublesFromTheFirstFailedAttempt() {
        assertThat(POLICY.nextAttemptAt(1, NOW)).isEqualTo(NOW.plusSeconds(30));
        assertThat(POLICY.nextAttemptAt(2, NOW)).isEqualTo(NOW.plusSeconds(60));
        assertThat(POLICY.nextAttemptAt(3, NOW)).isEqualTo(NOW.plusSeconds(120));
        assertThat(POLICY.nextAttemptAt(5, NOW)).isEqualTo(NOW.plusSeconds(480));
    }

    @Test
    void backoffStopsGrowingAtTheMaximumHoweverManyAttemptsFailed() {
        // 30s x 2^5 = 16 minutes, one step past the 15-minute cap.
        assertThat(POLICY.nextAttemptAt(6, NOW)).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(POLICY.nextAttemptAt(10_000, NOW)).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
    }

    @Test
    void aCommandBecomesOverdueAtTheAlertThreshold() {
        assertThat(POLICY.isOverdue(4)).isFalse();
        assertThat(POLICY.isOverdue(5)).isTrue();
    }

    @Test
    void claimsAtOrBeforeTheCutoffBelongToADispatcherPresumedDead() {
        assertThat(POLICY.staleClaimCutoff(NOW)).isEqualTo(NOW.minus(Duration.ofMinutes(2)));
    }

    @Test
    void anUnusablePolicyIsRejected() {
        Duration second = Duration.ofSeconds(1);
        assertThatIllegalArgumentException().isThrownBy(() -> new IdentityCommandPolicy(0, second, second, 1, second));
        assertThatIllegalArgumentException().isThrownBy(() -> new IdentityCommandPolicy(1, Duration.ZERO, second, 1, second));
        assertThatIllegalArgumentException().isThrownBy(
                () -> new IdentityCommandPolicy(1, Duration.ofSeconds(2), second, 1, second));
        assertThatIllegalArgumentException().isThrownBy(() -> new IdentityCommandPolicy(1, second, second, 0, second));
        assertThatIllegalArgumentException().isThrownBy(() -> new IdentityCommandPolicy(1, second, second, 1, Duration.ZERO));
    }
}
