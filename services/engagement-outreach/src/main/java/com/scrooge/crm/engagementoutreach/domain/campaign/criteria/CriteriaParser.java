package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * Turns admin-supplied JSON into validated criteria. Everything not explicitly allowed is
 * rejected: unknown fields, unknown or disallowed operators, wrong value types, unknown names,
 * empty lists and unexpected keys. Each error names the offending part with a JSON pointer.
 *
 * <pre>
 * criteria:    { "all": [ condition, ... ] }
 * condition:   { "field": "ageYears", "op": "between", "value": [25, 65] }
 * product fit: [ { "label": "Opened with SGD 50,000+", "condition": condition }, ... ]
 * </pre>
 */
public final class CriteriaParser {

    /** Large enough for any age, tenure or month count; small enough to catch typos. */
    static final int MAX_NUMBER = 1200;
    static final int MAX_LABEL_LENGTH = 80;

    private static final Set<String> CONDITION_KEYS = Set.of("field", "op", "value");
    private static final Set<String> PRODUCT_FIT_KEYS = Set.of("label", "condition");

    private CriteriaParser() {
    }

    public static CriteriaSpec parse(JsonNode criteria) {
        requireObject(criteria, "");
        for (String key : criteria.propertyNames()) {
            if (!key.equals("all")) {
                throw new CriteriaException("/" + key, "Only an 'all' list is supported; '" + key + "' is not");
            }
        }
        JsonNode all = criteria.get("all");
        if (all == null || !all.isArray() || all.isEmpty()) {
            throw new CriteriaException("/all", "'all' must be a non-empty list of conditions");
        }
        List<Condition> conditions = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            conditions.add(condition(all.get(i), "/all/" + i));
        }
        return new CriteriaSpec(conditions);
    }

    public static List<ProductFitRule> parseProductFit(JsonNode productFit) {
        if (productFit == null || !productFit.isArray()) {
            throw new CriteriaException("", "Product fit must be a list");
        }
        List<ProductFitRule> rules = new ArrayList<>();
        for (int i = 0; i < productFit.size(); i++) {
            String pointer = "/" + i;
            JsonNode rule = productFit.get(i);
            requireObject(rule, pointer);
            rejectUnknownKeys(rule, pointer, PRODUCT_FIT_KEYS);
            JsonNode label = rule.get("label");
            if (label == null || !label.isString() || label.stringValue().isBlank()
                    || label.stringValue().length() > MAX_LABEL_LENGTH) {
                throw new CriteriaException(pointer + "/label",
                        "A label of 1 to " + MAX_LABEL_LENGTH + " characters is required");
            }
            rules.add(new ProductFitRule(label.stringValue().strip(), condition(rule.get("condition"), pointer + "/condition")));
        }
        return rules;
    }

    private static Condition condition(JsonNode node, String pointer) {
        requireObject(node, pointer);
        rejectUnknownKeys(node, pointer, CONDITION_KEYS);

        String fieldName = requiredString(node, "field", pointer);
        CriteriaField field = CriteriaField.fromJson(fieldName).orElseThrow(() -> new CriteriaException(
                pointer + "/field", "Unknown field '" + fieldName + "'; allowed: " + allowedFields()));

        String opName = requiredString(node, "op", pointer);
        Operator op = Operator.fromJson(opName).orElseThrow(() -> new CriteriaException(
                pointer + "/op", "Unknown operator '" + opName + "'"));
        if (!field.operators().contains(op)) {
            throw new CriteriaException(pointer + "/op", "Operator '" + opName + "' is not allowed for "
                    + field.jsonName() + "; use " + jsonNames(field));
        }

        JsonNode value = node.get("value");
        String valuePointer = pointer + "/value";
        if (value == null) {
            throw new CriteriaException(valuePointer, "'value' is required");
        }
        return switch (field.kind()) {
            case NUMBER -> numberCondition(field, op, value, valuePointer);
            case ORDINAL -> {
                int position = field.vocabulary().indexOf(name(field, value, valuePointer));
                yield switch (op) {
                    case GTE -> new Condition.Range(field, op, position, field.vocabulary().size() - 1);
                    case LTE -> new Condition.Range(field, op, 0, position);
                    default -> new Condition.Range(field, op, position, position);
                };
            }
            case ONE_OF -> new Condition.OneOf(field, op, names(field, value, valuePointer));
            case SET -> new Condition.Contains(field, op, name(field, value, valuePointer));
        };
    }

    private static Condition numberCondition(CriteriaField field, Operator op, JsonNode value, String pointer) {
        if (op != Operator.BETWEEN) {
            int number = number(value, pointer);
            return op == Operator.GTE
                    ? new Condition.Range(field, op, number, Integer.MAX_VALUE)
                    : new Condition.Range(field, op, 0, number);
        }
        if (!value.isArray() || value.size() != 2) {
            throw new CriteriaException(pointer, "'between' needs exactly two numbers: [min, max]");
        }
        int min = number(value.get(0), pointer + "/0");
        int max = number(value.get(1), pointer + "/1");
        if (min > max) {
            throw new CriteriaException(pointer, "'between' needs min <= max");
        }
        return new Condition.Range(field, op, min, max);
    }

    private static int number(JsonNode value, String pointer) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0
                || value.intValue() > MAX_NUMBER) {
            throw new CriteriaException(pointer, "Expected a whole number from 0 to " + MAX_NUMBER);
        }
        return value.intValue();
    }

    private static String name(CriteriaField field, JsonNode value, String pointer) {
        if (!value.isString() || !field.vocabulary().contains(value.stringValue())) {
            throw new CriteriaException(pointer, "Expected one of " + field.vocabulary());
        }
        return value.stringValue();
    }

    private static Set<String> names(CriteriaField field, JsonNode value, String pointer) {
        if (!value.isArray() || value.isEmpty()) {
            throw new CriteriaException(pointer, "Expected a non-empty list of " + field.vocabulary());
        }
        Set<String> names = new HashSet<>();
        for (int i = 0; i < value.size(); i++) {
            if (!names.add(name(field, value.get(i), pointer + "/" + i))) {
                throw new CriteriaException(pointer + "/" + i, "Duplicate value");
            }
        }
        return names;
    }

    private static String requiredString(JsonNode node, String key, String pointer) {
        JsonNode value = node.get(key);
        if (value == null || !value.isString()) {
            throw new CriteriaException(pointer + "/" + key, "'" + key + "' is required and must be text");
        }
        return value.stringValue();
    }

    private static void requireObject(JsonNode node, String pointer) {
        if (node == null || !node.isObject()) {
            throw new CriteriaException(pointer, "Expected an object");
        }
    }

    private static void rejectUnknownKeys(JsonNode node, String pointer, Set<String> allowed) {
        for (String key : node.propertyNames()) {
            if (!allowed.contains(key)) {
                throw new CriteriaException(pointer + "/" + key, "Unexpected key '" + key + "'");
            }
        }
    }

    private static String allowedFields() {
        return Arrays.stream(CriteriaField.values()).map(CriteriaField::jsonName)
                .collect(Collectors.joining(", "));
    }

    private static String jsonNames(CriteriaField field) {
        return field.operators().stream().sorted().map(Operator::jsonName).collect(Collectors.joining(", "));
    }
}
