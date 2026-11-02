package com.scrooge.crm.engagementoutreach.domain.attempt;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The field rules for logging an attempt. Pure: everything it needs is an argument. These are
 * about whether the request makes sense; the contact rules (may this contact happen?) are
 * {@code ContactRules}.
 */
public final class AttemptValidator {

    private final LoggingSettings logging;

    public AttemptValidator(LoggingSettings logging) {
        this.logging = Objects.requireNonNull(logging, "logging");
    }

    /** @param occurredAt the request's time, already defaulted to now */
    public List<FieldViolation> validate(LogAttemptCommand command, Instant occurredAt, Instant now) {
        List<FieldViolation> violations = new ArrayList<>();
        if (occurredAt.isAfter(now.plus(Duration.ofMinutes(logging.futureSkewMinutes())))) {
            violations.add(new FieldViolation("occurredAt", "Cannot be in the future"));
        } else if (occurredAt.isBefore(now.minus(Duration.ofDays(logging.maxBackdateDays())))) {
            violations.add(new FieldViolation("occurredAt",
                    "Can be at most " + logging.maxBackdateDays() + " days in the past"));
        }
        if (command.purpose() == Purpose.CAMPAIGN) {
            violations.add(new FieldViolation("purpose", "Campaigns are no longer recorded; use RELATIONSHIP or SERVICE"));
        }
        OutcomeChannelPolicy.violation(command.direction(), command.channel(), command.outcome())
                .ifPresent(message -> violations.add(new FieldViolation("outcome", message)));
        checkCallback(command, now, violations);
        return violations;
    }

    private void checkCallback(LogAttemptCommand command, Instant now, List<FieldViolation> violations) {
        Instant callbackAt = command.callbackAt();
        if (command.outcome() != Outcome.CALLBACK_REQUESTED) {
            if (callbackAt != null) {
                violations.add(new FieldViolation("callbackAt", "Only a callback request has a callback time"));
            }
            return;
        }
        if (callbackAt == null) {
            violations.add(new FieldViolation("callbackAt", "A callback request needs a callback time"));
        } else if (!callbackAt.isAfter(now)) {
            violations.add(new FieldViolation("callbackAt", "Must be in the future"));
        } else if (callbackAt.isAfter(now.plus(Duration.ofDays(logging.maxCallbackDays())))) {
            violations.add(new FieldViolation("callbackAt",
                    "Can be at most " + logging.maxCallbackDays() + " days ahead"));
        }
    }
}
