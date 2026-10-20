package com.scrooge.crm.usermanagement.infrastructure.config;

import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Final audit store and dispatcher settings.
 *
 * <p>This is the class {@link AuditDispatchPolicy}'s javadoc promises: it "fails startup if
 * configuration disagrees" with the confirmed three-attempt decision. Validating here rather
 * than at first dispatch matters because the alternative is discovering a misconfigured retry
 * budget hours later, in the shape of audit events that were failed too early or retried too
 * long - neither of which can be repaired after the fact.
 *
 * <p>{@code region} is a {@code String} and not an AWS {@code Region}. The conventions confine
 * AWS SDK types to {@code infrastructure/dynamodb/}, so the conversion happens there.
 *
 * @param tableName         the final audit store's table
 * @param region            AWS region name, converted to an SDK type inside the adapter package
 * @param endpointOverride  a local emulator endpoint. Null in every deployed environment;
 *                          set only by {@code application-local.yml} and test fixtures
 * @param dispatcherEnabled whether this instance runs the dispatcher. The same image serves as
 *                          an API task or a dispatcher task, which is what makes the dispatcher
 *                          independently deployable without a second artefact
 * @param clientTableName optional separate store for non-User-Management events; defaults to tableName
 */
@ConfigurationProperties("crm.audit")
public record AuditProperties(
        String tableName,
        String region,
        URI endpointOverride,
        int batchSize,
        int maxAttempts,
        Duration retryBackoff,
        Duration claimTimeout,
        Duration pollInterval,
        boolean dispatcherEnabled,
        String clientTableName) {

    /** Existing single-table configurations retain their original routing. */
    public AuditProperties(String tableName, String region, URI endpointOverride, int batchSize,
            int maxAttempts, Duration retryBackoff, Duration claimTimeout, Duration pollInterval,
            boolean dispatcherEnabled) {
        this(tableName, region, endpointOverride, batchSize, maxAttempts, retryBackoff,
                claimTimeout, pollInterval, dispatcherEnabled, tableName);
    }

    /**
     * The ceiling on one delivery call, enforced on the SDK client as both the per-attempt and
     * the overall API-call timeout.
     *
     * <p>It exists to make a batch's worst-case duration computable, which is what
     * {@link #claimTimeout} has to be checked against.
     */
    public static final Duration MAX_DELIVERY_CALL = Duration.ofSeconds(3);

    @ConstructorBinding
    public AuditProperties {
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("crm.audit.table-name must be set");
        }
        if (clientTableName == null || clientTableName.isBlank()) {
            clientTableName = tableName;
        }
        if (region == null || region.isBlank()) {
            throw new IllegalArgumentException("crm.audit.region must be set");
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException("crm.audit.batch-size must be at least 1");
        }
        if (maxAttempts != AuditDispatchPolicy.CONFIRMED_MAX_ATTEMPTS) {
            throw new IllegalArgumentException(
                    "crm.audit.max-attempts must be " + AuditDispatchPolicy.CONFIRMED_MAX_ATTEMPTS
                            + ", a confirmed client decision (Q&A LCC11) rather than a tunable, but was "
                            + maxAttempts);
        }
        requirePositive(retryBackoff, "crm.audit.retry-backoff");
        requirePositive(claimTimeout, "crm.audit.claim-timeout");
        requirePositive(pollInterval, "crm.audit.poll-interval");

        // A batch must not be able to outlive its own claim. If it can, a sibling dispatcher
        // reclaims rows this one is still delivering: harmless to the final store, which answers
        // ALREADY_PRESENT, but it silently spends the attempt budget on work that was never
        // failing, so a healthy record can reach FAILED. Checked here because the failure is
        // invisible at runtime - nothing logs "this row was reclaimed too early".
        Duration worstCaseBatch = MAX_DELIVERY_CALL.multipliedBy(batchSize);
        if (worstCaseBatch.compareTo(claimTimeout) >= 0) {
            throw new IllegalArgumentException(
                    "crm.audit.batch-size " + batchSize + " x the " + MAX_DELIVERY_CALL
                            + " delivery-call ceiling is " + worstCaseBatch
                            + ", which does not fit inside crm.audit.claim-timeout " + claimTimeout
                            + "; lower the batch size or raise the claim timeout");
        }
    }

    private static void requirePositive(Duration value, String key) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(key + " must be a positive duration");
        }
    }

    /** The pure policy the dispatcher and the outbox entity decide with. */
    public AuditDispatchPolicy dispatchPolicy() {
        return new AuditDispatchPolicy(batchSize, maxAttempts, retryBackoff, claimTimeout);
    }
}
