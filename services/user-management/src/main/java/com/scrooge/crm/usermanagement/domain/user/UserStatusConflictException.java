package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import java.util.UUID;

/**
 * A lifecycle action the target's current account status does not allow: disabling a user who is
 * not active, or enabling one who is not disabled. Raised only after the actor's permission to
 * manage the target was confirmed, so nobody else can use it to learn the target's status.
 */
public class UserStatusConflictException extends RuntimeException {

    private final UUID userId;

    public UserStatusConflictException(UUID userId) {
        super("user's account status does not allow this operation: " + userId);
        this.userId = userId;
    }

    public UUID userId() {
        return userId;
    }
}
