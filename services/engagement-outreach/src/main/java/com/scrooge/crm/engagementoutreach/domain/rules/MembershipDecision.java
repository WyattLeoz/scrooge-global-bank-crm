package com.scrooge.crm.engagementoutreach.domain.rules;

import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import java.time.Instant;
import java.util.Objects;

/**
 * Where a client stands in one campaign, and why.
 *
 * @param rule the rule that decided it; {@code null} when ELIGIBLE
 * @param reason plain English, stored as {@code status_reason}; {@code null} when ELIGIBLE
 * @param availableFrom when a LIMITED or CALLBACK_HELD client becomes contactable again
 */
public record MembershipDecision(MembershipStatus status, RuleCode rule, String reason, Instant availableFrom) {

    public MembershipDecision {
        Objects.requireNonNull(status, "status");
    }

    static MembershipDecision eligible() {
        return new MembershipDecision(MembershipStatus.ELIGIBLE, null, null, null);
    }
}
