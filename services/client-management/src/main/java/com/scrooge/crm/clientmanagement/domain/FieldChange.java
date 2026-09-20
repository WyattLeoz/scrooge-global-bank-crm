package com.scrooge.crm.clientmanagement.domain;

import java.util.Objects;

public record FieldChange(
    String attribute,
    String before,
    String after
) {

    public FieldChange {
        Objects.requireNonNull(attribute, "attribute is required");
    }
}
