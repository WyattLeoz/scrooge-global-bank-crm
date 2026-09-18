package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

/**
 * A user's first and last name as one value, so the two cannot be swapped at a call site.
 *
 * <p>Bounded by the {@code crm_user} column width. Not trimmed, because no confirmed policy says
 * to; a blank name is rejected instead.
 */
public record UserName(String firstName, String lastName) {

    public static final int MAX_LENGTH = 50;

    public UserName {
        requireValid(firstName, "firstName");
        requireValid(lastName, "lastName");
    }

    private static void requireValid(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        if (value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(field + " must not exceed " + MAX_LENGTH + " characters");
        }
    }
}
