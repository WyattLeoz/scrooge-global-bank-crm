package com.scrooge.crm.engagementoutreach.domain.rules;

import java.time.Instant;
import java.util.Objects;

/**
 * One broken rule when logging an attempt.
 *
 * @param message plain English for the agent, e.g. "Already contacted today at 10:42"
 * @param hard true for 422 (cannot be acknowledged); false for 409 (can be acknowledged)
 * @param availableFrom when the rule stops applying, if it lifts on its own
 */
public record RuleViolation(RuleCode code, String message, boolean hard, Instant availableFrom) {

    public RuleViolation {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
    }
}
