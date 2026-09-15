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
        String tokenUse = token.getClaimAsString("token_use");
        String clientId = token.getClaimAsString("client_id");
        String subject = token.getSubject();

        if (!"access".equals(tokenUse)
            || clientId == null
            || !properties.allowedClientIds().contains(clientId)
            || subject == null
            || subject.isBlank()) {
            return OAuth2TokenValidatorResult.failure(INVALID_TOKEN);
        }
        return OAuth2TokenValidatorResult.success();
    }
}
