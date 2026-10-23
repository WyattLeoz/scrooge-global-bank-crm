package com.scrooge.crm.clientmanagement.infrastructure.cognito;

import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

public final class CognitoAccessTokenValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error INVALID_TOKEN = new OAuth2Error(
        "invalid_token",
        "The token is not an accepted Cognito access token",
        null
    );
    private final CognitoProperties properties;

    public CognitoAccessTokenValidator(CognitoProperties properties) {
        this.properties = properties;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        try {
            String tokenUse = token.getClaimAsString("token_use");
            String clientId = token.getClaimAsString("client_id");
            if ("access".equals(tokenUse) && properties.isOutreachClient(clientId) && token.getExpiresAt() != null) {
                return OAuth2TokenValidatorResult.success();
            }
            String subject = token.getSubject();
            String originJti = token.getClaimAsString("origin_jti");

            if (!"access".equals(tokenUse)
                || clientId == null
                || !properties.allowedClientIds().contains(clientId)
                || subject == null
                || subject.isBlank()
                || originJti == null
                || originJti.isBlank()
                || token.getClaimAsInstant("auth_time") == null) {
                return OAuth2TokenValidatorResult.failure(INVALID_TOKEN);
            }
            return OAuth2TokenValidatorResult.success();
        } catch (IllegalArgumentException exception) {
            return OAuth2TokenValidatorResult.failure(INVALID_TOKEN);
        }
    }
}
