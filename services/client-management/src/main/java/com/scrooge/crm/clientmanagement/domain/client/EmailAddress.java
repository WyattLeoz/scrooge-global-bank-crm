package com.scrooge.crm.clientmanagement.domain.client;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

public record EmailAddress(String value) {

    private static final Pattern VALID_EMAIL = Pattern.compile(
        "^[A-Z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Z0-9](?:[A-Z0-9-]{0,61}[A-Z0-9])?(?:\\.[A-Z0-9](?:[A-Z0-9-]{0,61}[A-Z0-9])?)+$",
        Pattern.CASE_INSENSITIVE
    );

    public EmailAddress {
        if (value == null) {
            throw new ClientValidationException("email", "email is required");
        }
        value = Normalizer.normalize(value.trim(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        if (value.length() > 254 || !VALID_EMAIL.matcher(value).matches()) {
            throw new ClientValidationException("email", "email must be a valid address");
        }
    }
}

