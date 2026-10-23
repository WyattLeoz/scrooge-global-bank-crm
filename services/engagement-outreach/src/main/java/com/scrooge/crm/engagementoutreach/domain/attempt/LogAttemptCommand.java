package com.scrooge.crm.engagementoutreach.domain.attempt;

import com.scrooge.crm.engagementoutreach.domain.rules.RuleCode;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * What the agent asked to record (spec §10 "Log request"). Never contains the agent, the score
 * or anything else the server derives.
 *
 * @param occurredAt when it happened; null means now
 * @param acknowledgedViolations soft rules the agent confirmed after a 409
 */
public record LogAttemptCommand(
        Direction direction, Channel channel, Purpose purpose, UUID campaignId, Outcome outcome, Instant callbackAt,
        Instant occurredAt, Integer durationSec, String notes, Set<RuleCode> acknowledgedViolations) {

    public LogAttemptCommand {
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(outcome, "outcome");
        acknowledgedViolations = acknowledgedViolations == null ? Set.of() : Set.copyOf(acknowledgedViolations);
    }
}
