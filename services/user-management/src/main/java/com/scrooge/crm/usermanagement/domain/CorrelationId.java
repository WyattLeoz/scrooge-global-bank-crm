package com.scrooge.crm.usermanagement.domain;

import java.util.UUID;

/**
 * Ties one audit record to the request that produced it.
 *
 * <p><b>Server-generated, never caller-supplied.</b> The HTTP contract defines exactly
 * one inbound correlation-like header, the required {@code Idempotency-Key}, and that
 * governs replay behaviour rather than log correlation. The confirmed design describes
 * an audit event's correlation information as identifying "the initiating protected
 * request", which the server is the authority on - so the value is minted per request
 * in {@code infrastructure/observability} and never read from an untrusted header.
 * Accepting one would also mean documenting a header the contract does not have.
 *
 * <p>Knows nothing about HTTP itself: the value arrives in {@code domain} as an
 * ordinary argument, which keeps {@code jakarta.servlet} out of this package while
 * still letting one identifier span an operational log line and an audit record.
 *
 * <p>Control characters are rejected even though values are generated locally. The
 * value reaches the SLF4J MDC and a log line, and a validating constructor is what
 * keeps that true if a future caller ever passes something less trustworthy.
 */
public record CorrelationId(String value) {

    /** Matches the {@code correlation_id} column width. */
    public static final int MAX_LENGTH = 128;

    public CorrelationId {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("correlationId must not be blank");
        }
        if (value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("correlationId must not exceed " + MAX_LENGTH + " characters");
        }
        if (containsControlCharacter(value)) {
            throw new IllegalArgumentException("correlationId must not contain control characters");
        }
    }

    /** Mints a correlation value for one initiating request. The only way to get one. */
    public static CorrelationId fresh() {
        return new CorrelationId(UUID.randomUUID().toString());
    }

    private static boolean containsControlCharacter(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return value;
    }
}
