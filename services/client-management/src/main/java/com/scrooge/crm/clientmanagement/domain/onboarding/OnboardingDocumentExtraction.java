package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Extracted data representation for an identity or proof-of-address document
 * produced by document-reader.
 */
public record OnboardingDocumentExtraction(
    String kind,
    List<String> names,
    LocalDate dateOfBirth,
    String address,
    LocalDate issueDate,
    LocalDate expiryDate,
    LocalDate periodTo,
    Map<String, String> foundAt
) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public OnboardingDocumentExtraction {
        names = names != null ? List.copyOf(names) : List.of();
        foundAt = foundAt != null ? Map.copyOf(foundAt) : Map.of();
    }

    /**
     * Parses the JSON output of the document-reader service into an {@link OnboardingDocumentExtraction}.
     *
     * @param json the raw JSON string from document-reader
     * @return the parsed extraction, or null if the input is null or blank
     */
    public static OnboardingDocumentExtraction fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode root = MAPPER.readTree(json);

            String kind = textOrNull(root.path("kind"));

            List<String> names = new ArrayList<>();
            JsonNode namesNode = root.path("names");
            if (namesNode.isArray()) {
                for (JsonNode n : namesNode) {
                    if (n.isTextual() && !n.asText().isBlank()) {
                        names.add(n.asText().strip());
                    }
                }
            }

            LocalDate dateOfBirth = parseDate(root.path("dateOfBirth"));
            String address = textOrNull(root.path("address"));
            LocalDate issueDate = parseDate(root.path("issueDate"));
            LocalDate expiryDate = parseDate(root.path("expiryDate"));
            LocalDate periodTo = parseDate(root.path("periodTo"));

            Map<String, String> foundAt = new LinkedHashMap<>();
            JsonNode foundAtNode = root.path("foundAt");
            if (foundAtNode.isObject()) {
                foundAtNode.forEachEntry((key, val) -> {
                    if (val.isTextual()) {
                        foundAt.put(key, val.asText());
                    }
                });
            }

            return new OnboardingDocumentExtraction(
                kind,
                names,
                dateOfBirth,
                address,
                issueDate,
                expiryDate,
                periodTo,
                foundAt
            );
        } catch (Exception failure) {
            throw new IllegalArgumentException("Failed to parse document extraction JSON", failure);
        }
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isTextual()) {
            return null;
        }
        String text = node.asText().strip();
        return text.isEmpty() || "null".equalsIgnoreCase(text) ? null : text;
    }

    private static LocalDate parseDate(JsonNode node) {
        String text = textOrNull(node);
        if (text == null) {
            return null;
        }
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
