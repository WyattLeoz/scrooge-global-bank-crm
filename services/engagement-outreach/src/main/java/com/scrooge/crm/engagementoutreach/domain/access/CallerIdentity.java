package com.scrooge.crm.engagementoutreach.domain.access;

import java.util.Objects;

/**
 * The CRM user behind a request, as User Management (or the demo roster) resolved it moments ago.
 * Never cached: a new one is resolved for every request (ADR 0001).
 */
public record CallerIdentity(String userId, Role role) {

    public CallerIdentity {
        Objects.requireNonNull(role, "role");
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId is required");
        }
    }
}
