package com.scrooge.crm.clientmanagement.domain.client;

import java.util.Arrays;

public enum Gender {
    MALE("Male"),
    FEMALE("Female"),
    NON_BINARY("Non-binary"),
    PREFER_NOT_TO_SAY("prefer not to say");

    private final String externalValue;

    Gender(String externalValue) {
        this.externalValue = externalValue;
    }

    public String externalValue() {
        return externalValue;
    }

    public static Gender fromExternalValue(String value) {
        return Arrays.stream(values())
            .filter(gender -> gender.externalValue.equals(value))
            .findFirst()
            .orElseThrow(() -> new ClientValidationException("gender", "gender must be an Appendix 2 value"));
    }
}

