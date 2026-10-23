package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import java.util.Objects;
import java.util.Set;

/** One parsed, validated condition. Evaluated in memory against {@link ClientAttributes}; never turned into SQL. */
public sealed interface Condition permits Condition.Range, Condition.OneOf, Condition.Contains {

    CriteriaField field();

    Operator op();

    boolean test(ClientAttributes client);

    /** For admins and agents, e.g. "Age 25-65" or "Has a Savings account". */
    String describe();

    /**
     * NUMBER and ORDINAL fields: {@code min <= value <= max}, both inclusive. For ORDINAL fields
     * the bounds are positions in the field's vocabulary.
     */
    record Range(CriteriaField field, Operator op, int min, int max) implements Condition {

        public Range {
            Objects.requireNonNull(field, "field");
            if (min > max) {
                throw new IllegalArgumentException("min must not exceed max");
            }
        }

        @Override
        public boolean test(ClientAttributes client) {
            int value = client.number(field);
            return value >= min && value <= max;
        }

        @Override
        public String describe() {
            String label = switch (field) {
                case AGE_YEARS -> "Age";
                case TENURE_MONTHS -> "Months as a client";
                case ACTIVE_ACCOUNT_COUNT -> "Active accounts";
                case MONTHS_SINCE_LAST_CONTACT -> "Months since last contact";
                default -> "Deposit band";
            };
            String low = bound(min);
            String high = bound(max);
            return switch (op) {
                case GTE -> label + " at least " + low;
                case LTE -> label + " at most " + high;
                case EQ -> label + " is " + low;
                default -> label + " " + low + " to " + high;
            };
        }

        private String bound(int value) {
            return field.kind() == CriteriaField.Kind.ORDINAL ? field.vocabulary().get(value) : Integer.toString(value);
        }
    }

    /** ONE_OF fields: the client's value is (IN) or is not (NOT_IN) one of {@code values}. */
    record OneOf(CriteriaField field, Operator op, Set<String> values) implements Condition {

        public OneOf {
            Objects.requireNonNull(field, "field");
            values = Set.copyOf(values);
        }

        @Override
        public boolean test(ClientAttributes client) {
            return values.contains(client.value(field)) == (op == Operator.IN);
        }

        @Override
        public String describe() {
            String listed = String.join(", ", field.vocabulary().stream().filter(values::contains).toList());
            return (op == Operator.IN ? "Engagement is " : "Engagement is not ") + listed;
        }
    }

    /** SET fields: the client's set does (INCLUDES) or does not (EXCLUDES) contain {@code value}. */
    record Contains(CriteriaField field, Operator op, String value) implements Condition {

        public Contains {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(value, "value");
        }

        @Override
        public boolean test(ClientAttributes client) {
            return client.values(field).contains(value) == (op == Operator.INCLUDES);
        }

        @Override
        public String describe() {
            boolean includes = op == Operator.INCLUDES;
            return field == CriteriaField.ACCOUNT_TYPES
                    ? (includes ? "Has a " : "Has no ") + value + " account"
                    : (includes ? "Converted to " : "Not yet converted to ") + value;
        }
    }
}
