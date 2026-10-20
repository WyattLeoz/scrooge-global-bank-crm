package com.scrooge.crm.clientmanagement.domain.security;

import java.time.Instant;

public record AuthorizationCheck(
    String subject,
    String originJti,
    Instant authTime,
    boolean activityEligible,
    boolean userInitiated
) {

    public AuthorizationCheck {
        if (subject == null || subject.isBlank() || originJti == null || originJti.isBlank() || authTime == null) {
            throw new IllegalArgumentException("Authorization check identity fields are required");
        }
    }

    public static AuthorizationCheck forApiRequest(AccessTokenIdentity identity, boolean userInitiated) {
        return new AuthorizationCheck(
            identity.subject(),
            identity.originJti(),
            identity.authTime(),
            true,
            userInitiated
        );
    }
}
