package com.scrooge.crm.engagementoutreach.domain.campaign.scoring;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.campaign.ScoringSettings;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ClientAttributes;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.ProductFitRule;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Everything the factors may look at for one (client, campaign) pair.
 *
 * @param attempts the client's attempts in the last 24 months (the longest look-back of any factor), any order
 * @param totalInitialDeposit the exact deposit in SGD, for the high-value threshold
 * @param calendar SGT date and month arithmetic; its clock is not read, {@code now} is used instead
 */
public record ScoringInput(
        Campaign campaign,
        ClientAttributes client,
        BigDecimal totalInitialDeposit,
        List<PastAttempt> attempts,
        Instant now,
        ScoringSettings weights,
        BusinessCalendar calendar) {

    public ScoringInput {
        Objects.requireNonNull(campaign, "campaign");
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(totalInitialDeposit, "totalInitialDeposit");
        attempts = List.copyOf(attempts);
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(weights, "weights");
        Objects.requireNonNull(calendar, "calendar");
    }

    /** Attempts made in the campaign being scored. */
    public Stream<PastAttempt> inThisCampaign() {
        return attempts.stream().filter(attempt -> campaign.campaignId().equals(attempt.campaignId()));
    }

    /** Whole SGT calendar months from {@code at} to now. */
    public long monthsAgo(Instant at) {
        return calendar.wholeMonthsBetween(at, now);
    }

    /** The campaign being scored. {@code product} is null for LIFECYCLE campaigns. */
    public record Campaign(UUID campaignId, CampaignKind kind, Product product, List<ProductFitRule> productFit) {
        public Campaign {
            Objects.requireNonNull(campaignId, "campaignId");
            Objects.requireNonNull(kind, "kind");
            productFit = List.copyOf(productFit);
        }
    }

    /** One past attempt, with the name of its campaign for reason texts. Campaign fields are null when there was none. */
    public record PastAttempt(
            UUID campaignId, String campaignName, Direction direction, Channel channel, Outcome outcome,
            Instant occurredAt) {
        public PastAttempt {
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(occurredAt, "occurredAt");
        }
    }
}
