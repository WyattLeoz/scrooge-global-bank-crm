package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import java.util.UUID;

/**
 * A mutation targeted a soft-deleted user. Deletion is terminal: the row is retained but never
 * modified, restored or re-enabled. Raised only after the actor's permission was confirmed, so an
 * actor who may not manage the target learns nothing about its state.
 */
public class UserDeletedException extends RuntimeException {

    private final UUID userId;

    public UserDeletedException(UUID userId) {
        super("user is deleted: " + userId);
        this.userId = userId;
    }

    public UUID userId() {
        return userId;
    }
}
