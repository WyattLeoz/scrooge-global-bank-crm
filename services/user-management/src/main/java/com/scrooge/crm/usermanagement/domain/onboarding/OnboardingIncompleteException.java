package com.scrooge.crm.usermanagement.domain.onboarding;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import java.util.UUID;

/**
 * The identity provider does not yet show both a permanent password and a verified TOTP factor for
 * this user, or holds no enabled profile for them. The CRM user stays pending; nothing is changed.
 */
public class OnboardingIncompleteException extends RuntimeException {

    private final UUID userId;

    public OnboardingIncompleteException(UUID userId) {
        super("onboarding is not complete at the identity provider for user " + userId);
        this.userId = userId;
    }

    public UUID userId() {
        return userId;
    }
}
