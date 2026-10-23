package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import com.scrooge.crm.engagementoutreach.domain.history.AttemptView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One attempt in the client's history (spec §10). {@code backdated}: logged more than an hour after it happened. */
public record AttemptResponse(
        UUID attemptId, Instant occurredAt, Instant recordedAt, String agentId, Direction direction, Channel channel,
        Purpose purpose, CampaignRef campaign, Integer attemptNumberInCampaign, Outcome outcome, Integer durationSec,
        String notes, Instant callbackAt, PriorityAtContact priorityAtContact, List<String> ruleOverrides,
        boolean backdated) {

    public record CampaignRef(UUID campaignId, String name) {
    }

    public record PriorityAtContact(int score, String tier) {
    }

    public static AttemptResponse from(AttemptView a) {
        return new AttemptResponse(a.attemptId(), a.occurredAt(), a.recordedAt(), a.agentId(), a.direction(),
                a.channel(), a.purpose(), a.campaignId() == null ? null : new CampaignRef(a.campaignId(), a.campaignName()),
                a.attemptNumberInCampaign(), a.outcome(), a.durationSec(), a.notes(), a.callbackAt(),
                a.priorityScore() == null ? null : new PriorityAtContact(a.priorityScore(), a.priorityTier()),
                a.ruleOverrides(), a.backdated());
    }
}
