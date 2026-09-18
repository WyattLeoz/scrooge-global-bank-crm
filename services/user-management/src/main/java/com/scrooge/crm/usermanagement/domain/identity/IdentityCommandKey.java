package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * Stops one logical identity change from being enqueued twice.
 *
 * <p>{@code uq_identity_command_outbox_idempotency} enforces uniqueness on this value. As with
 * {@link AuditIdempotencyKey}, every factory derives the key from a natural key of the operation
 * itself - there is no factory that invents one, because a freshly generated key would satisfy
 * the constraint while providing no idempotency at all.
 *
 * <p>Not a security primitive: {@link UUID#nameUUIDFromBytes} only folds arbitrary-length input
 * into the 128-character column.
 */
public record IdentityCommandKey(String value) {

    /** Matches the {@code idempotency_key} column width. */
    public static final int MAX_LENGTH = 128;

    public IdentityCommandKey {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("identity command key must not be blank");
        }
        if (value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("identity command key must not exceed " + MAX_LENGTH + " characters");
        }
    }

    /**
     * For a change that happens at most once per user. {@code CREATE_USER} is the case: a CRM user
     * is provisioned at the provider exactly once, however many times creation is retried.
     */
    public static IdentityCommandKey once(IdentityCommandType type, UUID userId) {
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        return derive(type, "once", userId.toString());
    }

    /**
     * For a change caused by one caller request, normally keyed on its {@code Idempotency-Key}.
     * The user is part of the key so one request key cannot collide across users.
     */
    public static IdentityCommandKey forRequest(IdentityCommandType type, UUID userId, String requestKey) {
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        if (requestKey == null || requestKey.isBlank()) {
            throw new IllegalArgumentException("requestKey must not be blank");
        }
        return derive(type, "request", userId.toString(), requestKey);
    }

    /** Length-prefixed, so no two distinct component lists can fold to the same seed. */
    private static IdentityCommandKey derive(IdentityCommandType type, String kind, String... components) {
        StringBuilder seed = new StringBuilder(type.name()).append(':').append(kind);
        for (String component : components) {
            seed.append(':').append(component.length()).append(':').append(component);
        }
        String digest = UUID.nameUUIDFromBytes(seed.toString().getBytes(StandardCharsets.UTF_8)).toString();
        return new IdentityCommandKey(type.name() + ':' + digest);
    }

    @Override
    public String toString() {
        return value;
    }
}
