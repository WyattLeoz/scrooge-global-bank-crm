package com.scrooge.crm.meetingcopilot.domain.audit;

import java.util.UUID;

/**
 * Ties one {@link CopilotEvent} to the request that produced it.
 * Server-generated, never caller-supplied - mirrors user-management's
 * {@code CorrelationId}.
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
    }

    /** Mints a correlation value for one initiating request. The only way to get one. */
    public static CorrelationId fresh() {
        return new CorrelationId(UUID.randomUUID().toString());
    }

    @Override
    public String toString() {
        return value;
    }
}
