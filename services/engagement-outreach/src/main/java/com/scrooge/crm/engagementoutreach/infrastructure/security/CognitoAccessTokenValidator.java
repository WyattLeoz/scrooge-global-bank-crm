package com.scrooge.crm.engagementoutreach.infrastructure.security;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Accepts only what the CRM's Cognito pool issues for a signed-in person: an <em>access</em>
 * token (not an ID token) for an allowed app client, with a UUID subject and the session claims
 * ({@code origin_jti}, {@code auth_time}) the User Management check needs. Anything else is a
 * 401 here rather than a failure later. Adapted from meeting-copilot's validator, plus the
 * session claims that client-management also requires.
 */
public final class CognitoAccessTokenValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error INVALID_TOKEN = new OAuth2Error(
            "invalid_token", "The token is not an accepted Cognito access token", null);

    private final Set<String> allowedClientIds;

    public CognitoAccessTokenValidator(Collection<String> allowedClientIds) {
        this.allowedClientIds = Set.copyOf(allowedClientIds);
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        String clientId = token.getClaimAsString("client_id");
        String originJti = token.getClaimAsString("origin_jti");
        boolean accepted = "access".equals(token.getClaimAsString("token_use"))
                && clientId != null
                && allowedClientIds.contains(clientId)
                && isUuid(token.getSubject())
                && originJti != null && !originJti.isBlank()
                && token.hasClaim("auth_time");
        return accepted ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(INVALID_TOKEN);
    }

    private static boolean isUuid(String value) {
        if (value == null) {
            return false;
        }
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
