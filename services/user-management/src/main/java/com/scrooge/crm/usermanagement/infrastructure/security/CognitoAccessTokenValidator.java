package com.scrooge.crm.usermanagement.infrastructure.security;

import java.time.Instant;
import java.util.Objects;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;

/**
 * Accepts only Cognito <b>access</b> tokens issued to an app client this service recognises.
 *
 * <p>Checks {@code client_id}, never {@code aud}. A Cognito access token carries no audience
 * unless resource binding was requested, so a validator that required one - or assumed it
 * equals the client ID, as it does in an ID token - would reject every valid token.
 * {@code token_use} must be {@code access}, which is what stops an ID token being presented in
 * an access token's place.
 *
 * <p>A token from the public human app client must also carry the claims a CRM session is
 * established from - subject, {@code origin_jti} and original {@code auth_time} - so that a
 * malformed human token fails here as 401 rather than later as a server error. A machine token
 * carries no user identity and is not required to.
 *
 * <p>Error descriptions are fixed strings. They reach the caller and the logs, so they never
 * echo the token or any of its claim values.
 */
public final class CognitoAccessTokenValidator implements OAuth2TokenValidator<Jwt> {

    static final String TOKEN_USE = "token_use";
    static final String CLIENT_ID = "client_id";
    static final String ORIGIN_JTI = "origin_jti";
    static final String AUTH_TIME = "auth_time";
    static final String SCOPE = "scope";

    private final ServiceAuthProperties auth;

    CognitoAccessTokenValidator(ServiceAuthProperties auth) {
        this.auth = Objects.requireNonNull(auth, "auth must not be null");
    }

    /**
     * The complete validator chain for this service's decoder.
     *
     * <p>Composed explicitly rather than from {@code JwtValidators.createDefault()}, whose type
     * check expects a {@code typ} header that Cognito tokens do not carry. Signature
     * verification is not a validator; the decoder performs it against the cached JWKS first.
     */
    public static OAuth2TokenValidator<Jwt> forProperties(ServiceAuthProperties auth) {
        return new DelegatingOAuth2TokenValidator<>(
                // JwtTimestampValidator passes a token with no expiry at all; this does not.
                new JwtClaimValidator<Instant>(JwtClaimNames.EXP, Objects::nonNull),
                new JwtTimestampValidator(),
                new JwtIssuerValidator(auth.issuerUri().toString()),
                new CognitoAccessTokenValidator(auth));
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        if (!"access".equals(token.getClaimAsString(TOKEN_USE))) {
            return failure("The token is not an access token.");
        }
        String clientId = token.getClaimAsString(CLIENT_ID);
        if (clientId == null || clientId.isBlank()) {
            return failure("The token names no app client.");
        }
        if (auth.callingServiceFor(clientId).isPresent()) {
            return OAuth2TokenValidatorResult.success();
        }
        if (auth.isHumanClient(clientId)) {
            return hasSessionClaims(token)
                    ? OAuth2TokenValidatorResult.success()
                    : failure("The token lacks the session claims a CRM user token carries.");
        }
        return failure("The token was issued to an unrecognised app client.");
    }

    private static boolean hasSessionClaims(Jwt token) {
        return isPresent(token.getSubject())
                && isPresent(token.getClaimAsString(ORIGIN_JTI))
                && authTime(token) != null;
    }

    /** Null when absent or not a timestamp, rather than an exception from claim conversion. */
    static Instant authTime(Jwt token) {
        try {
            return token.getClaimAsInstant(AUTH_TIME);
        } catch (IllegalArgumentException unconvertible) {
            return null;
        }
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }

    private static OAuth2TokenValidatorResult failure(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
