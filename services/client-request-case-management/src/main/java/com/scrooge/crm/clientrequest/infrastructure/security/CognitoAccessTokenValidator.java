package com.scrooge.crm.clientrequest.infrastructure.security;

import java.util.Set;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;

/**
 * Accepts only a signed-in staff member's Cognito access token from this app: unexpired, from the
 * pool's issuer, {@code token_use = access}, an allowed {@code client_id}, and the sign-in session
 * claims User Management checks ({@code sub}, {@code origin_jti}, {@code auth_time}). That turns
 * away ID tokens and every machine client's token, which carry no session. The error is a fixed
 * string; claims are never echoed.
 */
final class CognitoAccessTokenValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error INVALID_TOKEN =
        new OAuth2Error("invalid_token", "The token is not an accepted Cognito access token", null);

    private final OAuth2TokenValidator<Jwt> issuerAndTimestamps;
    private final Set<String> allowedClientIds;

    CognitoAccessTokenValidator(String issuer, Set<String> allowedClientIds) {
        this.issuerAndTimestamps = JwtValidators.createDefaultWithIssuer(issuer);
        this.allowedClientIds = Set.copyOf(allowedClientIds);
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        try {
            if (token.getExpiresAt() == null || issuerAndTimestamps.validate(token).hasErrors()
                || !"access".equals(token.getClaimAsString("token_use"))
                || !allowedClientIds.contains(token.getClaimAsString("client_id"))
                || isBlank(token.getSubject())
                || isBlank(token.getClaimAsString("origin_jti"))
                || token.getClaimAsInstant("auth_time") == null) {
                return OAuth2TokenValidatorResult.failure(INVALID_TOKEN);
            }
            return OAuth2TokenValidatorResult.success();
        } catch (IllegalArgumentException malformedClaim) {
            return OAuth2TokenValidatorResult.failure(INVALID_TOKEN);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
