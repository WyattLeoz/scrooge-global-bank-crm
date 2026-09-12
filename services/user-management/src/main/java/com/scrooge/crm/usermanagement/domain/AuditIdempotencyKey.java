package com.scrooge.crm.usermanagement.domain;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * Stops one logical operation from producing two audit events.
 *
 * <p>The outbox enforces uniqueness on this value, so a replayed mutation carrying
 * the same caller request key cannot append a second record for the same action.
 *
 * <p>Not a security primitive. {@link UUID#nameUUIDFromBytes} is MD5-based and is
 * used here only to fold an arbitrary-length caller key into the 128-character
 * column without collisions that matter at this scale. Nothing authenticates on it.
 */
public record AuditIdempotencyKey(String value) {

    /** Matches the {@code idempotency_key} column width. */
    public static final int MAX_LENGTH = 128;

    public AuditIdempotencyKey {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("idempotency key must not be blank");
        }
        if (value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("idempotency key must not exceed " + MAX_LENGTH + " characters");
        }
    }

    /**
     * A key that is stable across retries of one caller request.
     *
     * <p>Deterministic in {@code action} and {@code requestKey}, so the same request
     * replayed after a client timeout converges on the existing audit record instead
     * of creating a duplicate. Different actions within one request stay distinct.
     */
    public static AuditIdempotencyKey forRequest(AuditAction action, String requestKey) {
        Objects.requireNonNull(action, "action must not be null");
        if (requestKey == null || requestKey.isBlank()) {
            throw new IllegalArgumentException("requestKey must not be blank");
        }
        String seed = action.name() + ':' + requestKey;
        String digest = UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)).toString();
        return new AuditIdempotencyKey(action.name() + ':' + digest);
    }

    /**
     * A key for an event with no caller request to key on - a login establishing its
     * own session, or an event the dispatcher raises itself.
     *
     * <p>The event ID is already unique, so this is unique by construction.
     */
    public static AuditIdempotencyKey forEvent(AuditAction action, UUID eventId) {
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(eventId, "eventId must not be null");
        return new AuditIdempotencyKey(action.name() + ':' + eventId);
    }

    @Override
    public String toString() {
        return value;
    }
}
