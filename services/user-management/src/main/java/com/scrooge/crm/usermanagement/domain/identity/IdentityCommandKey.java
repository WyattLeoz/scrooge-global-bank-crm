package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditDenialReason;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import com.scrooge.crm.usermanagement.domain.audit.AuditRedriveService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;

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
