package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import java.util.Arrays;
import java.util.Optional;

/** Comparison operators of the criteria language, by their JSON names. */
public enum Operator {
    GTE("gte"), LTE("lte"), BETWEEN("between"), EQ("eq"), IN("in"), NOT_IN("notIn"), INCLUDES("includes"),
    EXCLUDES("excludes");

    private final String jsonName;

    Operator(String jsonName) {
        this.jsonName = jsonName;
    }

    public String jsonName() {
        return jsonName;
    }

    public static Optional<Operator> fromJson(String name) {
        return Arrays.stream(values()).filter(op -> op.jsonName.equals(name)).findFirst();
    }
}
