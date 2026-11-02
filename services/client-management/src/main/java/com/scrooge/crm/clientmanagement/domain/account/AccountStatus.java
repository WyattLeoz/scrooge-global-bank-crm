package com.scrooge.crm.clientmanagement.domain.account;

import java.util.Arrays;
import java.util.List;

/** An account's status when it is opened. The label is what the API and the database carry. */
public enum AccountStatus {
    ACTIVE("Active"),
    INACTIVE("Inactive"),
    PENDING("Pending");

    /** The API's accepted values, as one regular expression. Keep in step with the constants. */
    public static final String LABEL_PATTERN = "Active|Inactive|Pending";

    private final String label;

    AccountStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static List<String> labels() {
        return Arrays.stream(values()).map(AccountStatus::label).toList();
    }

    /** The status with this exact label; anything else is refused. */
    public static AccountStatus fromLabel(String label) {
        return Arrays.stream(values())
            .filter(status -> status.label.equals(label))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("account status must be one of " + labels()));
    }
}
