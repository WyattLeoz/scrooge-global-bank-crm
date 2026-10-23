package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.LogAttemptCommand;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleCode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * {@code POST /clients/{clientId}/attempts} (spec §10 "Log request"). Unknown fields are
 * rejected, so a client cannot send the agent id, a score or anything else the server derives.
 *
 * @param occurredAt when it happened; omitted means now
 */
public record LogAttemptRequest(
        @NotNull Direction direction,
        @NotNull Channel channel,
        @NotNull Purpose purpose,
        UUID campaignId,
        @NotNull Outcome outcome,
        Instant callbackAt,
        Instant occurredAt,
        @Min(0) @Max(14_400) Integer durationSec,
        @Size(max = 2_000) String notes,
        List<RuleCode> acknowledgedViolations) {

    public LogAttemptCommand toCommand() {
        return new LogAttemptCommand(direction, channel, purpose, campaignId, outcome, callbackAt, occurredAt,
                durationSec, notes, acknowledgedViolations == null ? Set.of() : Set.copyOf(acknowledgedViolations));
    }
}
