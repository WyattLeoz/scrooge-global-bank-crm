package com.scrooge.crm.clientmanagement.domain.client;

import java.text.Normalizer;
import java.util.Objects;
import java.util.regex.Pattern;

final class NormalizedText {

    private static final Pattern WHITESPACE = Pattern.compile("[\\p{Z}\\s]+");

    private NormalizedText() {
    }

    static String required(String value, String field, int minimum, int maximum) {
        if (value == null) {
            throw new ClientValidationException(field, field + " is required");
        }
        String normalized = WHITESPACE.matcher(Normalizer.normalize(value, Normalizer.Form.NFC).trim())
            .replaceAll(" ");
        int length = normalized.codePointCount(0, normalized.length());
        if (length < minimum || length > maximum) {
            throw new ClientValidationException(
                field,
                field + " must contain between " + minimum + " and " + maximum + " characters"
            );
        }
        return normalized;
    }

    static void requireEqual(String actual, String expected, String field) {
        if (!Objects.equals(actual, expected)) {
            throw new ClientValidationException(field, field + " must be " + expected);
        }
    }
}

