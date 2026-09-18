package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

import java.util.Objects;

/**
 * The outcome of one identity-provider command.
 *
 * @param subject the provider's stable subject for the profile; set only by a successful
 *        {@code createUser}, null otherwise
 * @param code a fixed diagnostic code for a non-successful outcome, such as
 *        {@code PROVIDER_THROTTLED}. Never provider message text, which can quote an email.
 */
public record IdentityCommandResult(IdentityOutcome outcome, String subject, String code) {

    public static final String PROFILE_MISSING = "PROFILE_MISSING";

    public IdentityCommandResult {
        Objects.requireNonNull(outcome, "outcome must not be null");
        if (outcome != IdentityOutcome.SUCCEEDED && (code == null || code.isBlank())) {
            throw new IllegalArgumentException("a non-successful outcome must carry a code");
        }
    }

    public static IdentityCommandResult succeeded() {
        return new IdentityCommandResult(IdentityOutcome.SUCCEEDED, null, null);
    }

    public static IdentityCommandResult succeeded(String subject) {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("subject must not be blank");
        }
        return new IdentityCommandResult(IdentityOutcome.SUCCEEDED, subject, null);
    }

    public static IdentityCommandResult transientFailure(String code) {
        return new IdentityCommandResult(IdentityOutcome.TRANSIENT, null, code);
    }

    public static IdentityCommandResult profileMissing() {
        return new IdentityCommandResult(IdentityOutcome.PROFILE_MISSING, null, PROFILE_MISSING);
    }

    public static IdentityCommandResult rejected(String code) {
        return new IdentityCommandResult(IdentityOutcome.REJECTED, null, code);
    }
}
