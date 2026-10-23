package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import java.util.Objects;

/** A product-fit rule (spec §8.3): when {@code condition} holds, the score gains points with {@code label} as the reason. */
public record ProductFitRule(String label, Condition condition) {

    public ProductFitRule {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(condition, "condition");
    }
}
