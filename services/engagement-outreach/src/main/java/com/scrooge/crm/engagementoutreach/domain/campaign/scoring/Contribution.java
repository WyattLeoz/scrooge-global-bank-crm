package com.scrooge.crm.engagementoutreach.domain.campaign.scoring;

import java.util.Objects;

/**
 * Points one factor adds to (or takes from) the score, with the reason shown to the agent.
 *
 * @param code the factor's code, e.g. {@code PRIOR_CONVERSION}
 * @param text plain English with real numbers, e.g. "Answered 4 of 6 recent calls"
 */
public record Contribution(String code, String text, int points) {

    public Contribution {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(text, "text");
    }
}
