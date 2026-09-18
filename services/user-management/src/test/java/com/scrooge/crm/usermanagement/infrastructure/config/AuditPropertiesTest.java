package com.scrooge.crm.usermanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The startup checks that keep a misconfigured audit dispatcher from ever running.
 *
 * <p>Each case here is a failure that is silent at runtime. A wrong attempt budget fails audit
 * events too early or retries them too long; a batch that outlives its claim burns the budget on
 * records that were never failing. Neither logs anything at the moment it goes wrong, which is
 * why they are startup errors rather than warnings.
 */
class AuditPropertiesTest {

    private static AuditProperties properties(int batchSize, int maxAttempts, Duration claimTimeout) {
        return new AuditProperties("crm_audit_event", "ap-southeast-1", null, batchSize, maxAttempts,
                Duration.ofSeconds(30), claimTimeout, Duration.ofSeconds(5), true);
    }

    private static AuditProperties valid() {
        return properties(25, AuditDispatchPolicy.CONFIRMED_MAX_ATTEMPTS, Duration.ofMinutes(2));
    }

    @Nested
    class AttemptBudget {

        @Test
        void aMaxAttemptsThatDisagreesWithTheConfirmedValueIsRejected() {
            // The confirmed decision is three (Q&A LCC11). This is the check
            // AuditDispatchPolicy's javadoc already promises callers.
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> properties(25, 5, Duration.ofMinutes(2)))
                    .withMessageContaining("confirmed client decision");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> properties(25, 1, Duration.ofMinutes(2)));
        }

        @Test
        void theConfirmedValueIsAccepted() {
            assertThat(valid().maxAttempts()).isEqualTo(3);
        }
    }

    @Nested
    class ClaimBudget {

        @Test
        void aBatchThatCouldOutliveItsOwnClaimIsRejected() {
            // 50 x 3s is 150s, past a 2m claim timeout: a sibling dispatcher would reclaim
            // rows this one is still delivering and spend their attempts invisibly.
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> properties(50, 3, Duration.ofMinutes(2)))
                    .withMessageContaining("claim-timeout");
        }

        @Test
        void aBatchThatFitsInsideItsClaimIsAccepted() {
            assertThat(properties(25, 3, Duration.ofMinutes(2)).batchSize()).isEqualTo(25);
        }

        @Test
        void theBoundaryIsExclusiveSoAWorstCaseBatchCannotEndExactlyAtTheTimeout() {
            // 40 x 3s is exactly 120s. Equal is rejected: finishing at the instant the claim
            // expires is a race, not a margin.
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> properties(40, 3, Duration.ofMinutes(2)));
            assertThat(properties(39, 3, Duration.ofMinutes(2)).batchSize()).isEqualTo(39);
        }

        @Test
        void aRaisedClaimTimeoutPermitsALargerBatch() {
            assertThat(properties(50, 3, Duration.ofMinutes(5)).batchSize()).isEqualTo(50);
        }
    }

    @Nested
    class RequiredSettings {

        @Test
        void aBlankTableNameIsRejected() {
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditProperties(
                    "  ", "ap-southeast-1", null, 25, 3, Duration.ofSeconds(30),
                    Duration.ofMinutes(2), Duration.ofSeconds(5), true));
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditProperties(
                    null, "ap-southeast-1", null, 25, 3, Duration.ofSeconds(30),
                    Duration.ofMinutes(2), Duration.ofSeconds(5), true));
        }

        @Test
        void aBlankRegionIsRejected() {
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditProperties(
                    "crm_audit_event", "", null, 25, 3, Duration.ofSeconds(30),
                    Duration.ofMinutes(2), Duration.ofSeconds(5), true));
        }

        @Test
        void nonPositiveDurationsAreRejected() {
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditProperties(
                    "crm_audit_event", "ap-southeast-1", null, 25, 3, Duration.ZERO,
                    Duration.ofMinutes(2), Duration.ofSeconds(5), true));
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditProperties(
                    "crm_audit_event", "ap-southeast-1", null, 25, 3, Duration.ofSeconds(30),
                    Duration.ofMinutes(-2), Duration.ofSeconds(5), true));
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditProperties(
                    "crm_audit_event", "ap-southeast-1", null, 25, 3, Duration.ofSeconds(30),
                    Duration.ofMinutes(2), Duration.ZERO, true));
        }

        @Test
        void aNonPositiveBatchSizeIsRejected() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> properties(0, 3, Duration.ofMinutes(2)));
        }

        @Test
        void anAbsentEndpointOverrideIsTheDeployedCase() {
            // Null, never an empty string. `${VAR:}` in application.yml would bind "" and
            // fail URI conversion instead of meaning "talk to the real service".
            assertThat(valid().endpointOverride()).isNull();
        }

        @Test
        void anEndpointOverrideIsCarriedThroughForLocalEmulators() {
            AuditProperties local = new AuditProperties("crm_audit_event", "us-east-1",
                    URI.create("http://localhost:4566"), 25, 3, Duration.ofSeconds(30),
                    Duration.ofMinutes(2), Duration.ofSeconds(5), false);

            assertThat(local.endpointOverride()).hasToString("http://localhost:4566");
        }
    }

    @Nested
    class DispatchPolicy {

        @Test
        void theDispatchPolicyMirrorsTheBoundConfiguration() {
            AuditProperties properties = valid();

            AuditDispatchPolicy policy = properties.dispatchPolicy();

            // The operator reads application.yml; the dispatcher must obey that and not
            // AuditDispatchPolicy.defaults(), whose batch size deliberately differs.
            assertThat(policy.batchSize()).isEqualTo(properties.batchSize());
            assertThat(policy.maxAttempts()).isEqualTo(properties.maxAttempts());
            assertThat(policy.retryBackoff()).isEqualTo(properties.retryBackoff());
            assertThat(policy.claimTimeout()).isEqualTo(properties.claimTimeout());
            assertThat(policy.batchSize()).isNotEqualTo(AuditDispatchPolicy.defaults().batchSize());
        }
    }
}
