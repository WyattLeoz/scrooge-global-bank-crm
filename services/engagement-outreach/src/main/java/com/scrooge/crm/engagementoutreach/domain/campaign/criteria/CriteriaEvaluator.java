package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import java.util.List;
import java.util.Optional;

/** Evaluates parsed criteria and product-fit rules against one client, in memory. Pure. */
public final class CriteriaEvaluator {

    private CriteriaEvaluator() {
    }

    public static boolean matches(CriteriaSpec spec, ClientAttributes client) {
        return firstFailingCondition(spec, client).isEmpty();
    }

    /**
     * The first condition, in order, that this client fails. The admin preview counts these per
     * condition to show which one excludes the most clients.
     */
    public static Optional<Condition> firstFailingCondition(CriteriaSpec spec, ClientAttributes client) {
        return spec.conditions().stream().filter(condition -> !condition.test(client)).findFirst();
    }

    /** The product-fit rules this client matches, in their configured order. */
    public static List<ProductFitRule> matchingProductFit(List<ProductFitRule> rules, ClientAttributes client) {
        return rules.stream().filter(rule -> rule.condition().test(client)).toList();
    }
}
