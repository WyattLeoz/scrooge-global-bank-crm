package com.scrooge.crm.clientmanagement.domain.migration;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Canonical, deterministic content digest for the account cutover.
 *
 * <p>
 * The encoding reproduces the shape recorded at Phase 0 in
 * {@code docs/consolidation/account-migration-counts.sql}: each row becomes a canonical JSON array
 * ({@code jsonb_build_array(...)::text}), timestamps are normalized to UTC with a fixed microsecond
 * format, and the aggregate digest hashes the per-row arrays joined by a newline
 * ({@code string_agg(..., E'\n')}). The difference is only the digest function: the recorded SQL uses
 * {@code md5}, while this migration uses SHA-256 because the ledger column constrains digests to 64
 * lowercase hex characters (a 128-bit md5 digest would not fit and is not collision-resistant).
 * Because a one-way digest cannot be computed identically in SQL and Java for the rehearsal
 * comparison, the rehearsal additionally compares the decoded identifier and lifecycle sets
 * directly.
 */
public final class AccountMigrationDigest {

    private static final DateTimeFormatter TIMESTAMP =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);

    private AccountMigrationDigest() {
    }

    /** Normalizes an instant to UTC with a fixed microsecond format, or {@code null}. */
    public static String timestamp(Instant instant) {
        if (instant == null) {
            return null;
        }
        // PostgreSQL's to_char(..., 'US') renders microseconds; truncate any sub-microsecond digits
        // so the Java and recorded encodings agree.
        Instant micros = instant.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        return TIMESTAMP.format(micros);
    }

    /** Renders a date in ISO form, or {@code null}. */
    public static String date(LocalDate date) {
        return date == null ? null : date.toString();
    }

    /** Renders a fixed-precision decimal in plain form, or {@code null}. */
    public static String decimal(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }

    /**
     * SHA-256 (lowercase hex) of one canonical JSON array row. Absent values encode as the JSON
     * literal {@code null}; a present string is JSON-quoted and escaped, so an absent value and the
     * four-character string {@code "null"} never collide.
     */
    public static String recordDigest(List<String> fields) {
        StringBuilder json = new StringBuilder();
        json.append('[');
        for (int index = 0; index < fields.size(); index++) {
            if (index > 0) {
                // PostgreSQL renders jsonb arrays with a comma-space separator; match it exactly so
                // the Java digest equals string_agg(jsonb_build_array(...)::text, ...).
                json.append(", ");
            }
            appendJsonValue(json, fields.get(index));
        }
        json.append(']');
        return sha256Hex(json.toString());
    }

    /** SHA-256 (lowercase hex) of the newline-joined record digests, in caller order. */
    public static String aggregateDigest(List<String> recordDigests) {
        return sha256Hex(String.join("\n", recordDigests));
    }

    private static void appendJsonValue(StringBuilder json, String value) {
        if (value == null) {
            json.append("null");
            return;
        }
        json.append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (character < 0x20) {
                        json.append(String.format("\\u%04x", (int) character));
                    } else {
                        json.append(character);
                    }
                }
            }
        }
        json.append('"');
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte current : hash) {
                hex.append(Character.forDigit((current >> 4) & 0xF, 16));
                hex.append(Character.forDigit(current & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required", impossible);
        }
    }
}
