package com.scrooge.crm.usermanagement.domain.notification;

import com.scrooge.crm.usermanagement.domain.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Stable idempotency keys for notification delivery attempts. */
public record NotificationKey(String value) {

    public static final int MAX_LENGTH = 128;

    public NotificationKey {
        if (value == null || value.isBlank() || value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("notification key must be non-blank and at most " + MAX_LENGTH + " characters");
        }
    }

    /** A resend has a distinct expiry and consequently a distinct delivery record. */
    public static NotificationKey codeFor(UUID requestId, Instant expiresAt) {
        return derive(NotificationType.EMAIL_CHANGE_CODE, requestId, Objects.requireNonNull(expiresAt, "expiresAt").toString());
    }

    public static NotificationKey changedNoticeFor(UUID requestId) {
        return derive(NotificationType.EMAIL_CHANGED_NOTICE, requestId);
    }

    private static NotificationKey derive(NotificationType type, UUID requestId, String... inputs) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(requestId, "requestId");
        String seed = type + ":" + requestId + ":" + String.join(":", inputs);
        return new NotificationKey(type + ":" + UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)));
    }
}
