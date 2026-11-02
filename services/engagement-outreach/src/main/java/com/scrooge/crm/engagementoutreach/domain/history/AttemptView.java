package com.scrooge.crm.engagementoutreach.domain.history;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One attempt as the client page shows it. Also stored inside replayable log responses; those
 * written by earlier releases carry campaign and priority fields, which are ignored.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AttemptView(
        UUID attemptId, Instant occurredAt, Instant recordedAt, String agentId, Direction direction,
        Channel channel, Purpose purpose, Outcome outcome, Integer durationSec, String notes, Instant callbackAt,
        List<String> ruleOverrides) {

    /** Logged more than this long after it happened shows as "logged later". */
    public static final Duration BACKDATED_AFTER = Duration.ofHours(1);

    public AttemptView {
        ruleOverrides = ruleOverrides == null ? List.of() : List.copyOf(ruleOverrides);
    }

    public boolean backdated() {
        return Duration.between(occurredAt, recordedAt).compareTo(BACKDATED_AFTER) > 0;
    }
}
