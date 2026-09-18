package com.scrooge.crm.usermanagement.domain.notification;

import com.scrooge.crm.usermanagement.domain.*;

import java.util.Objects;

/** A provider result carrying only a fixed diagnostic code, never provider message text. */
public record NotificationResult(NotificationOutcome outcome, String code) {

    public NotificationResult {
        Objects.requireNonNull(outcome, "outcome");
        if (outcome != NotificationOutcome.DELIVERED && (code == null || code.isBlank())) {
            throw new IllegalArgumentException("a non-delivered notification result needs a code");
        }
    }

    public static NotificationResult delivered() { return new NotificationResult(NotificationOutcome.DELIVERED, null); }
    public static NotificationResult transientFailure(String code) { return new NotificationResult(NotificationOutcome.TRANSIENT, code); }
    public static NotificationResult rejected(String code) { return new NotificationResult(NotificationOutcome.REJECTED, code); }
}
