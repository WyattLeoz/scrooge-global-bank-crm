package com.scrooge.crm.clientrequest.domain.documents;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a document's raw text into what an agent needs at a glance: what kind of document it is,
 * the useful fields on it, and which checklist item it probably satisfies. Heuristics only; the agent
 * decides. NRIC/FIN numbers never leave this class unmasked. Pure: no I/O.
 */
public final class DocumentAnalysis {

    static final int EXCERPT_CHARS = 1500;
    private static final int MAX_PER_FIELD = 3;

    private static final Pattern NRIC = Pattern.compile("\\b([STFGM])(\\d{7})([A-Z])\\b");
    private static final Pattern POSTAL = Pattern.compile("(?i)\\bsingapore\\s*(\\d{6})\\b");
    private static final Pattern DATE = Pattern.compile(
        "(?i)\\b(\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4}|\\d{4}-\\d{2}-\\d{2}|\\d{1,2}\\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\s+\\d{4})\\b");
    private static final Pattern AMOUNT = Pattern.compile("(?i)(?:S\\$|SGD\\s?|\\$)\\s?-?\\d{1,3}(?:,\\d{3})*(?:\\.\\d{2})");
    private static final Pattern NAME_LABEL = Pattern.compile("(?i)^\\s*name\\s*[:\\-]?\\s*(.*)$");

    private DocumentAnalysis() {
    }

    public record Field(String label, String value) {
    }

    public record Result(DocumentType type, List<Field> fields, RequirementCode suggested, String excerpt) {
    }

    public static Result analyse(String text, RequestCategory category) {
        String safe = text == null ? "" : text;
        String upper = safe.toUpperCase(Locale.ROOT);
        List<Field> fields = new ArrayList<>();

        Set<String> nrics = new LinkedHashSet<>();
        Matcher nric = NRIC.matcher(safe);
        while (nric.find() && nrics.size() < MAX_PER_FIELD) {
            nrics.add(mask(nric.group(1), nric.group(2), nric.group(3)));
        }
        nrics.forEach(value -> fields.add(new Field("NRIC/FIN", value)));

        name(safe).ifPresent(value -> fields.add(new Field("Name", value)));
        addresses(safe).forEach(value -> fields.add(new Field("Address", value)));
        distinct(DATE, safe).forEach(value -> fields.add(new Field("Date", value)));
        distinct(AMOUNT, safe).forEach(value -> fields.add(new Field("Amount", value.replaceAll("\\s+", ""))));

        DocumentType type = type(upper, !nrics.isEmpty(), !addresses(safe).isEmpty());
        return new Result(type, List.copyOf(fields), suggestion(type, category), excerpt(safe));
    }

    private static DocumentType type(String upper, boolean hasNric, boolean hasAddress) {
        if (containsAny(upper, "IDENTITY CARD", "REPUBLIC OF SINGAPORE", "PASSPORT", "NATIONALITY", "DATE OF BIRTH", "COUNTRY OF BIRTH")
            || (hasNric && containsAny(upper, "SEX", "RACE", "DATE OF ISSUE"))) {
            return DocumentType.IDENTITY;
        }
        if (containsAny(upper, "STATEMENT", "TRANSACTION", "OPENING BALANCE", "CLOSING BALANCE", "CARD NO", "ACCOUNT NO")) {
            return DocumentType.STATEMENT;
        }
        if (hasAddress && containsAny(upper, "BILL", "INVOICE", "UTILITIES", "ELECTRICITY", "SP GROUP", "TENANCY", "LEASE", "AMOUNT DUE", "SERVICE ADDRESS")) {
            return DocumentType.ADDRESS_PROOF;
        }
        if (hasNric) {
            return DocumentType.IDENTITY;
        }
        return hasAddress ? DocumentType.ADDRESS_PROOF : DocumentType.OTHER;
    }

    private static RequirementCode suggestion(DocumentType type, RequestCategory category) {
        return switch (category) {
            case PERSONAL_DETAILS_CHANGE -> switch (type) {
                case IDENTITY -> RequirementCode.IDENTITY_DOCUMENT;
                case ADDRESS_PROOF -> RequirementCode.PROOF_OF_NEW_DETAILS;
                default -> null;
            };
            case TRANSACTION_DISPUTE -> type == DocumentType.STATEMENT ? RequirementCode.STATEMENT : null;
            case GENERAL_ENQUIRY -> null;
        };
    }

    /** The NRIC/FIN prefix, the last three digits and the checksum letter, e.g. S****567A. */
    static String mask(String prefix, String digits, String checksum) {
        return prefix + "****" + digits.substring(4) + checksum;
    }

    /** The text with every NRIC/FIN masked, shortened for display. */
    static String excerpt(String text) {
        String masked = NRIC.matcher(text).replaceAll(m -> mask(m.group(1), m.group(2), m.group(3)));
        String trimmed = masked.strip();
        return trimmed.length() <= EXCERPT_CHARS ? trimmed : trimmed.substring(0, EXCERPT_CHARS) + "…";
    }

    private static java.util.Optional<String> name(String text) {
        String[] lines = text.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            Matcher label = NAME_LABEL.matcher(lines[i]);
            if (label.matches()) {
                String value = label.group(1).strip();
                if (value.isEmpty() && i + 1 < lines.length) {
                    value = lines[i + 1].strip();
                }
                if (!value.isEmpty() && value.length() <= 80 && !NRIC.matcher(value).find()) {
                    return java.util.Optional.of(value);
                }
            }
        }
        return java.util.Optional.empty();
    }

    /** "Singapore 123456" and the line before it, which is usually the street. */
    private static List<String> addresses(String text) {
        String[] lines = text.split("\\R");
        Set<String> found = new LinkedHashSet<>();
        for (int i = 0; i < lines.length && found.size() < MAX_PER_FIELD; i++) {
            Matcher postal = POSTAL.matcher(lines[i]);
            if (postal.find()) {
                String street = i > 0 ? lines[i - 1].strip() : "";
                String line = lines[i].strip();
                found.add(street.isEmpty() || NRIC.matcher(street).find() ? line : street + ", " + line);
            }
        }
        return List.copyOf(found);
    }

    private static List<String> distinct(Pattern pattern, String text) {
        Set<String> found = new LinkedHashSet<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find() && found.size() < MAX_PER_FIELD) {
            found.add(matcher.group().strip());
        }
        return List.copyOf(found);
    }

    private static boolean containsAny(String upper, String... needles) {
        for (String needle : needles) {
            if (upper.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
