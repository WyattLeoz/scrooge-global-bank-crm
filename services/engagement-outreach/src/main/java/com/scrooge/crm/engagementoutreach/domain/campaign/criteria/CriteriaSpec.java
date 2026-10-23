package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import java.util.List;

/** A campaign's criteria: every condition must hold (AND). Built only by {@link CriteriaParser}. */
public record CriteriaSpec(List<Condition> conditions) {

    public CriteriaSpec {
        conditions = List.copyOf(conditions);
    }

    public List<String> describe() {
        return conditions.stream().map(Condition::describe).toList();
    }
}
