package com.scrooge.crm.engagementoutreach.domain.access;

import java.time.Instant;

/**
 * What the authorization check needs from a validated access token.
 *
 * @param subject the token's {@code sub}
 * @param originJti the sign-in session the token belongs to
 * @param authTime when the user signed in
 * @param userInitiated whether a person (not a background refresh) made this request; User
 *     Management only extends the session's inactivity timer for these
 */
public record AuthorizationRequest(String subject, String originJti, Instant authTime, boolean userInitiated) {

    public AuthorizationRequest {
        if (subject == null || subject.isBlank() || originJti == null || originJti.isBlank() || authTime == null) {
            throw new IllegalArgumentException("subject, originJti and authTime are required");
        }
    }
}
