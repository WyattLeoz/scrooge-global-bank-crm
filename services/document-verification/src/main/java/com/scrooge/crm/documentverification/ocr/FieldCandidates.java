package com.scrooge.crm.documentverification.ocr;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Conservative label:value matching. Raw OCR lines remain the authoritative evidence. */
public final class FieldCandidates {
    private static final Map<String,Pattern> LABELS = new LinkedHashMap<>();
    static {
        LABELS.put("fullName", Pattern.compile("^(?:full name|name)\\s*[:：]\\s*(.+)$", Pattern.CASE_INSENSITIVE));
        LABELS.put("documentNumber", Pattern.compile("^(?:document (?:number|no)|id (?:number|no))\\s*[:：]\\s*(.+)$", Pattern.CASE_INSENSITIVE));
        LABELS.put("dateOfBirth", Pattern.compile("^(?:date of birth|dob)\\s*[:：]\\s*(.+)$", Pattern.CASE_INSENSITIVE));
        LABELS.put("expiryDate", Pattern.compile("^(?:expiry date|expiration date)\\s*[:：]\\s*(.+)$", Pattern.CASE_INSENSITIVE));
    }
    private FieldCandidates() {}
    public static Map<String,Object> from(List<Map<String,Object>> lines) {
        Map<String,Object> fields = new LinkedHashMap<>();
        for (var entry : LABELS.entrySet()) {
            List<Map<String,Object>> candidates = new ArrayList<>();
            for (var line : lines) {
                var match = entry.getValue().matcher(String.valueOf(line.get("text")).strip());
                if (match.matches()) candidates.add(Map.of("value", match.group(1).strip(), "lineId", line.get("id"), "ocrConfidence", line.get("confidence")));
            }
            fields.put(entry.getKey(), Map.of("status", candidates.isEmpty() ? "MISSING" : candidates.size() == 1 ? "CANDIDATE" : "AMBIGUOUS",
                "candidates", candidates));
        }
        return fields;
    }
}
