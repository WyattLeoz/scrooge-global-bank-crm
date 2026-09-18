package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

import java.time.Duration;
import java.time.Instant;

/**
 * When a failed identity command is retried, when it is overdue for an operator's attention, and
 * when a claim has gone stale.
 *
 * <p>Pure: no Spring, no I/O, no clock. Every input arrives as a parameter.
 *
 * <p><b>Unlike audit delivery, a transient failure is never given up on.</b> The spec requires a
 * command whose provider is unavailable to be retained and retried with alerting, so the local
 * change it follows - a deletion above all - is never left unreconciled. Retries back off to
 * {@code maxBackoff} and continue; {@link #isOverdue} is the alert signal. Only a terminal
 * provider answer, such as a missing profile, ends a command in FAILED.
 *
 * @param alertAfterAttempts the attempt count from which a still-pending command is overdue
 * @param claimTimeout how long a claim may stand before its dispatcher is presumed dead
 */
public record IdentityCommandPolicy(
        int batchSize, Duration retryBackoff, Duration maxBackoff, int alertAfterAttempts, Duration claimTimeout) {

    /** 2^30 x any positive backoff is far beyond every sane cap, so shifting further is pointless. */
    private static final int MAX_EXPONENT = 30;

    public IdentityCommandPolicy {
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be at least 1");
        }
        requirePositive(retryBackoff, "retryBackoff");
        requirePositive(maxBackoff, "maxBackoff");
        if (maxBackoff.compareTo(retryBackoff) < 0) {
            throw new IllegalArgumentException("maxBackoff must not be shorter than retryBackoff");
        }
        if (alertAfterAttempts < 1) {
            throw new IllegalArgumentException("alertAfterAttempts must be at least 1");
        }
        requirePositive(claimTimeout, "claimTimeout");
    }

    /** Exponential from the first failed attempt, capped at {@code maxBackoff}. */
    public Instant nextAttemptAt(int attemptCount, Instant now) {
        int exponent = Math.min(MAX_EXPONENT, Math.max(0, attemptCount - 1));
        Duration backoff = retryBackoff.multipliedBy(1L << exponent);
        return now.plus(backoff.compareTo(maxBackoff) > 0 ? maxBackoff : backoff);
    }

    /** Whether a command that has used {@code attemptCount} attempts needs an operator. */
    public boolean isOverdue(int attemptCount) {
        return attemptCount >= alertAfterAttempts;
    }

    /** Claims made at or before this instant belong to a dispatcher presumed dead. */
    public Instant staleClaimCutoff(Instant now) {
        return now.minus(claimTimeout);
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
