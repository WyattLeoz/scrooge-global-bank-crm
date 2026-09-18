package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import java.util.UUID;

/** An invitation can only be resent while its user is still pending onboarding. */
public class UserNotPendingException extends RuntimeException {

    private final UUID userId;

    public UserNotPendingException(UUID userId) {
        super("user is not pending onboarding: " + userId);
        this.userId = userId;
    }

    public UUID userId() {
        return userId;
    }
}
