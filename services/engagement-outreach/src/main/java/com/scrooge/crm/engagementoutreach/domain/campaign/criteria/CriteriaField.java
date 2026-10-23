package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The fixed vocabulary campaigns may target (spec §8.1). Anything not listed here cannot be
 * targeted: there is deliberately no gender, nationality or other protected attribute.
 * Adding a field is a change to this enum and to {@link ClientAttributes} (QA-M1).
 */
public enum CriteriaField {
    AGE_YEARS("ageYears", Kind.NUMBER, ops(Operator.GTE, Operator.LTE, Operator.BETWEEN), List.of()),
    TENURE_MONTHS("tenureMonths", Kind.NUMBER, ops(Operator.GTE, Operator.LTE, Operator.BETWEEN), List.of()),
    ENGAGEMENT_STATE("engagementState", Kind.ONE_OF, ops(Operator.IN, Operator.NOT_IN), names(EngagementState.values())),
    ACCOUNT_TYPES("accountTypes", Kind.SET, ops(Operator.INCLUDES, Operator.EXCLUDES),
            List.of("Savings", "Checking", "Business")),
    ACTIVE_ACCOUNT_COUNT("activeAccountCount", Kind.NUMBER, ops(Operator.GTE, Operator.LTE), List.of()),
    DEPOSIT_BAND("depositBand", Kind.ORDINAL, ops(Operator.GTE, Operator.LTE, Operator.EQ), names(DepositBand.values())),
    MONTHS_SINCE_LAST_CONTACT("monthsSinceLastContact", Kind.NUMBER, ops(Operator.GTE, Operator.LTE), List.of()),
    CONVERTED_PRODUCTS("convertedProducts", Kind.SET, ops(Operator.INCLUDES, Operator.EXCLUDES), names(Product.values()));

    /** How a field's values are written and compared. */
    public enum Kind {
        /** Whole number; compared with gte, lte, between. */
        NUMBER,
        /** Named value with an order (deposit band); compared by position. */
        ORDINAL,
        /** Single named value; tested with in / notIn. */
        ONE_OF,
        /** Set of named values; tested with includes / excludes. */
        SET
    }

    private final String jsonName;
    private final Kind kind;
    private final Set<Operator> operators;
    private final List<String> vocabulary;

    CriteriaField(String jsonName, Kind kind, Set<Operator> operators, List<String> vocabulary) {
        this.jsonName = jsonName;
        this.kind = kind;
        this.operators = operators;
        this.vocabulary = vocabulary;
    }

    public String jsonName() {
        return jsonName;
    }

    public Kind kind() {
        return kind;
    }

    public Set<Operator> operators() {
        return operators;
    }

    /** Allowed values for named fields, in order (the order matters for ORDINAL). Empty for numbers. */
    public List<String> vocabulary() {
        return vocabulary;
    }

    public static Optional<CriteriaField> fromJson(String name) {
        return Arrays.stream(values()).filter(field -> field.jsonName.equals(name)).findFirst();
    }

    private static Set<Operator> ops(Operator first, Operator... rest) {
        return Set.copyOf(EnumSet.of(first, rest));
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }
}
