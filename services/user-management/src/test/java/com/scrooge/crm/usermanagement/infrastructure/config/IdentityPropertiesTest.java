package com.scrooge.crm.usermanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandPolicy;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class IdentityPropertiesTest {

    private static IdentityProperties properties(
            String userPoolId, String region, int batchSize, Duration retryBackoff, Duration maxBackoff,
            int alertAfterAttempts, Duration claimTimeout, Duration pollInterval) {
        return new IdentityProperties(userPoolId, region, null, batchSize, retryBackoff, maxBackoff,
                alertAfterAttempts, claimTimeout, pollInterval, false);
    }

    private static IdentityProperties valid() {
        return properties("ap-southeast-1_TestPool", "ap-southeast-1", 10, Duration.ofSeconds(30),
                Duration.ofMinutes(15), 5, Duration.ofMinutes(2), Duration.ofSeconds(5));
    }

    @Test
    void theConfiguredValuesAreTheOnesThePolicyEnforces() {
        IdentityCommandPolicy policy = valid().identityCommandPolicy();

        assertThat(policy).isEqualTo(new IdentityCommandPolicy(
                10, Duration.ofSeconds(30), Duration.ofMinutes(15), 5, Duration.ofMinutes(2)));
    }

    @Test
    void aMissingUserPoolOrRegionFailsStartup() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties(" ", "ap-southeast-1", 10, Duration.ofSeconds(30), Duration.ofMinutes(15), 5,
                        Duration.ofMinutes(2), Duration.ofSeconds(5)))
                .withMessageContaining("crm.identity.user-pool-id");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties("pool", null, 10, Duration.ofSeconds(30), Duration.ofMinutes(15), 5,
                        Duration.ofMinutes(2), Duration.ofSeconds(5)))
                .withMessageContaining("crm.identity.region");
    }

    @Test
    void unusableRetryAndPollSettingsFailStartup() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties("pool", "region", 0, Duration.ofSeconds(30), Duration.ofMinutes(15), 5,
                        Duration.ofMinutes(2), Duration.ofSeconds(5)))
                .withMessageContaining("crm.identity.batch-size");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties("pool", "region", 10, Duration.ZERO, Duration.ofMinutes(15), 5,
                        Duration.ofMinutes(2), Duration.ofSeconds(5)))
                .withMessageContaining("crm.identity.retry-backoff");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties("pool", "region", 10, Duration.ofMinutes(20), Duration.ofMinutes(15), 5,
                        Duration.ofMinutes(2), Duration.ofSeconds(5)))
                .withMessageContaining("crm.identity.max-backoff");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties("pool", "region", 10, Duration.ofSeconds(30), Duration.ofMinutes(15), 0,
                        Duration.ofMinutes(2), Duration.ofSeconds(5)))
                .withMessageContaining("crm.identity.alert-after-attempts");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties("pool", "region", 10, Duration.ofSeconds(30), Duration.ofMinutes(15), 5,
                        Duration.ofMinutes(2), null))
                .withMessageContaining("crm.identity.poll-interval");
    }

    @Test
    void aBatchThatCouldOutliveItsOwnClaimFailsStartup() {
        // Each command may take two provider calls - a create and its reconciliation read - of up
        // to three seconds each: 20 x 6s = 120s, which does not fit inside a two-minute claim.
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties("pool", "region", 20, Duration.ofSeconds(30), Duration.ofMinutes(15), 5,
                        Duration.ofMinutes(2), Duration.ofSeconds(5)))
                .withMessageContaining("crm.identity.claim-timeout");
        assertThatNoException()
                .isThrownBy(() -> properties("pool", "region", 19, Duration.ofSeconds(30), Duration.ofMinutes(15), 5,
                        Duration.ofMinutes(2), Duration.ofSeconds(5)));
    }
}
