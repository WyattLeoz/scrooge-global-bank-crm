package com.scrooge.crm.usermanagement.domain;

import java.util.UUID;

/**
 * Ties one audit record to the request that produced it.
 *
 * <p>Knows nothing about HTTP: extraction from a header happens in
 * {@code infrastructure/observability}, and the value arrives here as an ordinary
 * argument. That keeps {@code jakarta.servlet} out of {@code domain} while still
 * letting a correlation value span an operational log line and an audit record.
 *
 * <p>Control characters are rejected because this value reaches the SLF4J MDC and a
 * log line. A caller-supplied newline would otherwise let an attacker forge log
 * entries.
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

    public static CorrelationId fresh() {
        return new CorrelationId(UUID.randomUUID().toString());
    }

    /**
     * Accepts a caller-supplied value, or generates one when it is missing or
     * unusable.
     *
     * <p>Never throws. An inbound correlation header is a diagnostic convenience, so
     * a malformed one must not fail an otherwise valid request - it is replaced.
     */
    public static CorrelationId acceptedOrFresh(String headerValue) {
        if (headerValue == null || headerValue.isBlank()
                || headerValue.length() > MAX_LENGTH
                || containsControlCharacter(headerValue)) {
            return fresh();
        }
        return new CorrelationId(headerValue);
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
