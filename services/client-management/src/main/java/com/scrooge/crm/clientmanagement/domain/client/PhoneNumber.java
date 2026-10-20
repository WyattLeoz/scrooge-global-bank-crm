package com.scrooge.crm.clientmanagement.domain.client;

import java.util.regex.Pattern;

public record PhoneNumber(String value) {

    private static final Pattern PRESENTATION = Pattern.compile("^\\+?[0-9 ()-]+$");

    public PhoneNumber {
        if (value == null || !PRESENTATION.matcher(value.trim()).matches()) {
            throw new ClientValidationException("phoneNumber", "phoneNumber must contain only digits and supported separators");
        }
        String digits = value.replaceAll("\\D", "");
        if (digits.length() < 10 || digits.length() > 15) {
            throw new ClientValidationException("phoneNumber", "phoneNumber must contain between 10 and 15 digits");
        }
        value = "+" + digits;
    }
}

