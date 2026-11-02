package com.scrooge.crm.usermanagement.domain.audit;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * One failed sign-in as Cognito's user-activity log recorded it, reduced to what the audit needs.
 *
 * <p>Carries no IP address, device or location: the sign-in-events Lambda drops them before the
 * message is queued, and nothing here could hold them.
 *
 * @param eventId Cognito's event ID, the natural key of the audit record
 * @param userName the Cognito username, which in this pool is the CRM user's ID
 * @param occurredAt when Cognito evaluated the attempt
 * @param challenges each challenge Cognito ran and its result, such as Password / Failure
 * @param riskDecision threat protection's decision, such as PASS or Block; null when absent
 */
public record FailedSignIn(
        String eventId, String userName, Instant occurredAt, List<Challenge> challenges, String riskDecision) {

    public FailedSignIn {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(userName, "userName must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        challenges = challenges == null ? List.of() : List.copyOf(challenges);
    }

    public record Challenge(String name, String response) {

        public Challenge {
            Objects.requireNonNull(name, "name must not be null");
            Objects.requireNonNull(response, "response must not be null");
        }

        boolean failed() {
            return "Failure".equalsIgnoreCase(response);
        }

        boolean isPassword() {
            return "Password".equalsIgnoreCase(name);
        }

        /** Cognito names TOTP as Mfa here; SMS_MFA and SOFTWARE_TOKEN_MFA are read the same way. */
        boolean isMfa() {
            return name.toUpperCase(java.util.Locale.ROOT).contains("MFA");
        }
    }
}
