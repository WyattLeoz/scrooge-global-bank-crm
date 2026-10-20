package com.scrooge.crm.clientmanagement.domain.security;

import java.time.Instant;
import java.util.UUID;

public record AuthorizationDecision(
    boolean granted,
    UUID userId,
    UserRole role,
    UserAccountStatus accountStatus,
    AuthorizationDenialReason denialReason,
    Instant checkedAt
) {

    public AuthorizationDecision {
        if (checkedAt == null) {
            throw new IllegalArgumentException("Authorization checked time is required");
        }
        if (granted && (userId == null || role == null || accountStatus == null || denialReason != null)) {
            throw new IllegalArgumentException("Granted authorization decision is incomplete");
        }
        if (!granted && (userId != null || role != null || accountStatus != null || denialReason == null)) {
            throw new IllegalArgumentException("Denied authorization decision is invalid");
        }
    }
}
