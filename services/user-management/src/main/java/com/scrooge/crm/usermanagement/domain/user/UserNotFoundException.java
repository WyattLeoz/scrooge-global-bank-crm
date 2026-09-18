package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import java.util.UUID;

/**
 * No user has this stable ID - or, on a normal read, the user is deleted. Both cases produce the
 * same problem, so a read cannot reveal that a deleted row exists.
 */
public class UserNotFoundException extends RuntimeException {

    private final UUID userId;

    public UserNotFoundException(UUID userId) {
        super("user not found: " + userId);
        this.userId = userId;
    }

    public UUID userId() {
        return userId;
    }
}
