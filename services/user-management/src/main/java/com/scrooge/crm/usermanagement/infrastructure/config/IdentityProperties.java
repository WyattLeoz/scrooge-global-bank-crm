package com.scrooge.crm.usermanagement.infrastructure.config;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandPolicy;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Identity provider and identity-command dispatcher settings.
 *
 * <p>{@code region} is a {@code String}, not an AWS {@code Region}: SDK types stay inside
 * {@code infrastructure/cognito/}, where the conversion happens.
 *
 * @param userPoolId the Cognito user pool CRM users live in
 * @param endpointOverride a local endpoint for test fixtures only; null in every deployed environment
 * @param dispatcherEnabled whether this task runs the identity-command dispatcher. The same image
 *        serves API and dispatcher tasks.
 */
@ConfigurationProperties("crm.identity")
public record IdentityProperties(
        String userPoolId,
        String region,
        URI endpointOverride,
        int batchSize,
        Duration retryBackoff,
        Duration maxBackoff,
        int alertAfterAttempts,
        Duration claimTimeout,
        Duration pollInterval,
        boolean dispatcherEnabled) {

    /** The ceiling on one provider call, enforced on the SDK client as the attempt and call timeout. */
    public static final Duration MAX_PROVIDER_CALL = Duration.ofSeconds(3);

    /** A create that finds an existing profile reads it back, so one command can take two calls. */
    static final int PROVIDER_CALLS_PER_COMMAND = 2;

    public IdentityProperties {
        if (userPoolId == null || userPoolId.isBlank()) {
            throw new IllegalArgumentException("crm.identity.user-pool-id must be set");
        }
        if (region == null || region.isBlank()) {
            throw new IllegalArgumentException("crm.identity.region must be set");
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException("crm.identity.batch-size must be at least 1");
        }
        requirePositive(retryBackoff, "crm.identity.retry-backoff");
        requirePositive(maxBackoff, "crm.identity.max-backoff");
        if (maxBackoff.compareTo(retryBackoff) < 0) {
            throw new IllegalArgumentException("crm.identity.max-backoff must not be shorter than crm.identity.retry-backoff");
        }
        if (alertAfterAttempts < 1) {
            throw new IllegalArgumentException("crm.identity.alert-after-attempts must be at least 1");
        }
        requirePositive(claimTimeout, "crm.identity.claim-timeout");
        requirePositive(pollInterval, "crm.identity.poll-interval");

        // A batch must not outlive its own claim, or a sibling dispatcher recovers rows this one is
        // still calling the provider for. Harmless to the provider, whose commands converge, but it
        // spends attempts on work that was never failing and pushes healthy commands into backoff.
        Duration worstCaseBatch = MAX_PROVIDER_CALL.multipliedBy((long) PROVIDER_CALLS_PER_COMMAND * batchSize);
        if (worstCaseBatch.compareTo(claimTimeout) >= 0) {
            throw new IllegalArgumentException("crm.identity.batch-size " + batchSize + " can take " + worstCaseBatch
                    + ", which does not fit inside crm.identity.claim-timeout " + claimTimeout
                    + "; lower the batch size or raise the claim timeout");
        }
    }

    private static void requirePositive(Duration value, String key) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(key + " must be a positive duration");
        }
    }

    /** The pure policy the dispatcher and the outbox entity decide with. */
    public IdentityCommandPolicy identityCommandPolicy() {
        return new IdentityCommandPolicy(batchSize, retryBackoff, maxBackoff, alertAfterAttempts, claimTimeout);
    }
}
