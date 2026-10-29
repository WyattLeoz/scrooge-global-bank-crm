package com.scrooge.crm.clientrequest.domain.documents;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One result from the document reader (lambdas/document-reader): what it read off the file stored under {@code key},
 * or why it did not. The reader reads the document only; the change the client asks for is added from their email by
 * {@link RequestedChanges}.
 *
 * @param extraction what was read, when status is READ; requestedAddress and requestedName are always null here
 * @param detail     why it was not read, when status is not READ
 */
public record ReaderResult(String key, ReadingStatus status, Extraction extraction, String detail, String model) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** @throws IllegalArgumentException when the message is not a reader result */
    public static ReaderResult parse(String message) {
        try {
            return from(JSON.readTree(message));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("not a document reader result", e);
        }
    }

    public static ReaderResult from(JsonNode node) {
        ReadingStatus status = ReadingStatus.valueOf(node.get("status").asString());
        JsonNode read = node.get("extraction");
        Extraction extraction = status == ReadingStatus.READ ? extraction(read) : null;
        return new ReaderResult(text(node, "key"), status, extraction, text(node, "detail"), text(node, "model"));
    }

    private static Extraction extraction(JsonNode read) {
        List<String> names = new ArrayList<>();
        read.path("names").forEach(n -> names.add(n.asString()));
        List<Extraction.Line> lines = new ArrayList<>();
        read.path("transactions").forEach(t -> lines.add(new Extraction.Line(date(text(t, "date")), text(t, "description"),
            text(t, "amount") == null ? null : new BigDecimal(text(t, "amount")))));
        Map<String, String> foundAt = new HashMap<>();
        read.path("foundAt").properties().forEach(e -> foundAt.put(e.getKey(), e.getValue().asString()));
        return new Extraction(DocumentKind.valueOf(read.get("kind").asString()), names, text(read, "address"),
            date(text(read, "issueDate")), date(text(read, "expiryDate")), text(read, "issuer"), date(text(read, "periodFrom")),
            date(text(read, "periodTo")), lines, null, null, foundAt, ReadingWarning.from(read.path("warnings")));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    private static LocalDate date(String value) {
        return value == null ? null : LocalDate.parse(value);
    }
}
