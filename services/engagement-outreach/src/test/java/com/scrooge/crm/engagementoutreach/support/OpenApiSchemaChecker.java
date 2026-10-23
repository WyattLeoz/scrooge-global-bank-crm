package com.scrooge.crm.engagementoutreach.support;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Copied from meeting-copilot's test support (same file, same behaviour). A deliberately small
 * OpenAPI 3.x schema checker, enough to hold a stand-in to a real service's
 * published contract: types (incl. 3.1 type arrays and 3.0 {@code nullable}), required, enum, const,
 * formats (uuid, date, date-time, email), arrays, {@code allOf}/{@code anyOf}/{@code oneOf}, and
 * "no undeclared properties" over the merged {@code allOf} property set. It does not implement
 * numeric bounds or patterns - this is a drift alarm, not a validator for production traffic.
 */
public final class OpenApiSchemaChecker {

    private final JsonNode document;

    public OpenApiSchemaChecker(JsonNode document) {
        this.document = document;
    }

    /** The schema an operation documents for a status and media type, or a missing node. */
    public JsonNode responseSchema(String path, String method, int status, String mediaType) {
        JsonNode response = resolve(document.path("paths").path(path).path(method).path("responses").path(String.valueOf(status)));
        return response.path("content").path(mediaType).path("schema");
    }

    public boolean documents(String path, String method, int status) {
        return !document.path("paths").path(path).path(method).path("responses").path(String.valueOf(status)).isMissingNode();
    }

    public JsonNode schema(String name) {
        return document.path("components").path("schemas").path(name);
    }

    /** Human-readable differences between {@code value} and {@code schema}; empty means it conforms. */
    public List<String> check(JsonNode schema, JsonNode value) {
        List<String> problems = new ArrayList<>();
        walk(schema, value, "$", true, problems);
        return problems;
    }

    private void walk(JsonNode rawSchema, JsonNode value, String at, boolean checkUnknown, List<String> out) {
        JsonNode schema = resolve(rawSchema);
        if (schema.isMissingNode() || schema.isNull()) {
            out.add(at + ": the contract documents no schema here");
            return;
        }
        if (value.isNull()) {
            if (!allowsNull(schema)) {
                out.add(at + ": null where the contract does not allow null");
            }
            return;
        }
        if (schema.has("allOf")) {
            for (JsonNode member : schema.get("allOf")) {
                walk(member, value, at, false, out);
            }
        }
        for (String combinator : List.of("anyOf", "oneOf")) {
            if (schema.has(combinator)) {
                boolean anyMatches = false;
                for (JsonNode member : schema.get(combinator)) {
                    List<String> attempt = new ArrayList<>();
                    walk(member, value, at, checkUnknown, attempt);
                    anyMatches |= attempt.isEmpty();
                }
                if (!anyMatches) {
                    out.add(at + ": matches none of " + combinator);
                }
            }
        }
        checkType(schema, value, at, out);
        if (schema.has("enum") && stream(schema.get("enum")).noneMatch(option -> option.asText().equals(value.asText()))) {
            out.add(at + ": '" + value.asText() + "' is not one of " + schema.get("enum"));
        }
        if (schema.has("const") && !schema.get("const").asText().equals(value.asText())) {
            out.add(at + ": '" + value.asText() + "' is not the constant " + schema.get("const"));
        }
        if (value.isString()) {
            checkFormat(schema.path("format").asText(""), value.asText(), at, out);
        }
        if (value.isObject()) {
            checkObject(schema, value, at, checkUnknown, out);
        }
        if (value.isArray() && schema.has("items")) {
            int index = 0;
            for (JsonNode item : value) {
                walk(schema.get("items"), item, at + "[" + index++ + "]", true, out);
            }
        }
    }

    private void checkObject(JsonNode schema, JsonNode value, String at, boolean checkUnknown, List<String> out) {
        Set<String> declared = new LinkedHashSet<>();
        Set<String> required = new LinkedHashSet<>();
        collect(schema, declared, required);
        for (String name : required) {
            if (!value.has(name)) {
                out.add(at + "." + name + ": required by the contract but absent");
            }
        }
        for (String name : value.propertyNames()) {
            JsonNode propertySchema = findProperty(schema, name);
            if (propertySchema == null) {
                if (checkUnknown && !declared.isEmpty()) {
                    out.add(at + "." + name + ": not declared by the contract");
                }
            } else {
                walk(propertySchema, value.get(name), at + "." + name, true, out);
            }
        }
    }

    /** Declared and required property names across the schema and its allOf members. */
    private void collect(JsonNode rawSchema, Set<String> declared, Set<String> required) {
        JsonNode schema = resolve(rawSchema);
        schema.path("properties").propertyNames().forEach(declared::add);
        schema.path("required").forEach(name -> required.add(name.asText()));
        schema.path("allOf").forEach(member -> collect(member, declared, required));
    }

    private JsonNode findProperty(JsonNode rawSchema, String name) {
        JsonNode schema = resolve(rawSchema);
        if (schema.path("properties").has(name)) {
            return schema.path("properties").get(name);
        }
        for (JsonNode member : schema.path("allOf")) {
            JsonNode found = findProperty(member, name);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private void checkType(JsonNode schema, JsonNode value, String at, List<String> out) {
        JsonNode type = schema.get("type");
        if (type == null) {
            return;
        }
        List<String> allowed = new ArrayList<>();
        if (type.isArray()) {
            type.forEach(t -> allowed.add(t.asText()));
        } else {
            allowed.add(type.asText());
        }
        boolean ok = allowed.stream().anyMatch(t -> switch (t) {
            case "string" -> value.isString();
            case "integer" -> value.isIntegralNumber();
            case "number" -> value.isNumber();
            case "boolean" -> value.isBoolean();
            case "array" -> value.isArray();
            case "object" -> value.isObject();
            default -> true;
        });
        if (!ok) {
            out.add(at + ": expected " + allowed + " but was " + value.getNodeType());
        }
    }

    private static void checkFormat(String format, String text, String at, List<String> out) {
        try {
            switch (format) {
                case "uuid" -> UUID.fromString(text);
                case "date" -> LocalDate.parse(text);
                case "date-time" -> OffsetDateTime.parse(text);
                case "email" -> {
                    if (!text.contains("@")) {
                        throw new IllegalArgumentException("not an email");
                    }
                }
                default -> { }
            }
        } catch (RuntimeException e) {
            out.add(at + ": '" + text + "' is not a valid " + format);
        }
    }

    private boolean allowsNull(JsonNode schema) {
        if (schema.path("nullable").asBoolean(false)) {
            return true;
        }
        JsonNode type = schema.get("type");
        if (type != null && type.isArray() && stream(type).anyMatch(t -> "null".equals(t.asText()))) {
            return true;
        }
        for (String combinator : List.of("anyOf", "oneOf")) {
            for (JsonNode member : schema.path(combinator)) {
                if (allowsNull(resolve(member))) {
                    return true;
                }
            }
        }
        for (JsonNode member : schema.path("allOf")) {
            if (allowsNull(resolve(member))) {
                return true;
            }
        }
        return false;
    }

    private JsonNode resolve(JsonNode node) {
        JsonNode current = node;
        while (current != null && current.has("$ref")) {
            String ref = current.get("$ref").asText();
            current = document.at(ref.startsWith("#") ? ref.substring(1) : ref);
        }
        return current == null ? document.path("__missing__") : current;
    }

    private static java.util.stream.Stream<JsonNode> stream(JsonNode array) {
        List<JsonNode> items = new ArrayList<>();
        array.forEach(items::add);
        return items.stream();
    }
}
