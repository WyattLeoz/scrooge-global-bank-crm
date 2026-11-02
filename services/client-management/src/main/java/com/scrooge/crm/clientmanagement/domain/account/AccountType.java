package com.scrooge.crm.clientmanagement.domain.account;

import java.util.Arrays;
import java.util.List;

/** The kinds of bank account a client can hold. The label is what the API and the database carry. */
public enum AccountType {
    SAVINGS("Savings"),
    CHECKING("Checking"),
    BUSINESS("Business");

    /** The API's accepted values, as one regular expression. Keep in step with the constants. */
    public static final String LABEL_PATTERN = "Savings|Checking|Business";

    private final String label;

    AccountType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static List<String> labels() {
        return Arrays.stream(values()).map(AccountType::label).toList();
    }

    /** The type with this exact label; anything else is refused. */
    public static AccountType fromLabel(String label) {
        return Arrays.stream(values())
            .filter(type -> type.label.equals(label))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("account type must be one of " + labels()));
    }
}
