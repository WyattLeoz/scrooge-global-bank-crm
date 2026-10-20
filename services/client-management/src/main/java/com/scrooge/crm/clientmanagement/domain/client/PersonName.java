package com.scrooge.crm.clientmanagement.domain.client;

import java.util.regex.Pattern;

public record PersonName(String value) {

    private static final Pattern VALID_NAME = Pattern.compile("[\\p{L}\\p{M}]+(?: [\\p{L}\\p{M}]+)*");

    public PersonName {
        value = NormalizedText.required(value, "name", 2, 50);
        if (!VALID_NAME.matcher(value).matches()) {
            throw new ClientValidationException("name", "name must contain only Unicode letters, marks, and spaces");
        }
    }

    public static PersonName of(String value, String field) {
        try {
            return new PersonName(value);
        } catch (ClientValidationException exception) {
            throw new ClientValidationException(field, exception.getMessage().replace("name", field));
        }
    }
}

