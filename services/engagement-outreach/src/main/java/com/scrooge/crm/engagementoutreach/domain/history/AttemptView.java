package com.scrooge.crm.engagementoutreach.domain.history;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One attempt as the client page shows it.
 *
 * @param attemptNumberInCampaign 1 for the first outbound attempt in its campaign, 2 for the
 *     next...; derived on read so it stays right after a backdated insert. Null for inbound
 *     attempts and attempts with no campaign.
 * @param priorityScore the score in the attempt's campaign when it was made; null if none
 */
public record AttemptView(
        UUID attemptId, Instant occurredAt, Instant recordedAt, String agentId, Direction direction,
        Channel channel, Purpose purpose, UUID campaignId, String campaignName, Integer attemptNumberInCampaign,
        Outcome outcome, Integer durationSec, String notes, Instant callbackAt, Integer priorityScore,
        String priorityTier, List<String> ruleOverrides) {

    /** Logged more than this long after it happened shows as "logged later". */
    public static final Duration BACKDATED_AFTER = Duration.ofHours(1);

    public AttemptView {
        ruleOverrides = List.copyOf(ruleOverrides);
    }

    public boolean backdated() {
        return Duration.between(occurredAt, recordedAt).compareTo(BACKDATED_AFTER) > 0;
    }
}
