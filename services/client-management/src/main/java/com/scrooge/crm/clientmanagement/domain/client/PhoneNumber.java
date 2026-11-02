package com.scrooge.crm.clientmanagement.domain.client;

import java.util.regex.Pattern;

/**
 * A phone number in international form: "+", then 10 to 15 digits and nothing else. Spaces, dashes and
 * brackets are rejected rather than stripped, so what is stored is what the caller sent.
 */
public record PhoneNumber(String value) {

    private static final Pattern INTERNATIONAL = Pattern.compile("^\\+\\d{10,15}$");

    public PhoneNumber {
        if (value == null || !INTERNATIONAL.matcher(value.strip()).matches()) {
            throw new ClientValidationException("phoneNumber",
                "phoneNumber must be + followed by 10 to 15 digits, with no spaces or separators");
        }
        value = value.strip();
    }
}
