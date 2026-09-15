package com.scrooge.crm.clientmanagement.infrastructure.cognito;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class CognitoAccessTokenValidatorTest {

    private final CognitoAccessTokenValidator validator = new CognitoAccessTokenValidator(properties());

    @Test
    void validAccessTokenFromAllowedClientSucceeds() {
        assertThat(validator.validate(token("access", "frontend-client", "agent-123")).hasErrors()).isFalse();
    }

    @Test
    void idTokenIsRejected() {
        assertThat(validator.validate(token("id", "frontend-client", "agent-123")).hasErrors()).isTrue();
    }

    @Test
    void accessTokenFromUnexpectedClientAudienceIsRejected() {
        assertThat(validator.validate(token("access", "other-client", "agent-123")).hasErrors()).isTrue();
    }

    @Test
    void tokenWithoutSubjectIsRejected() {
        assertThat(validator.validate(token("access", "frontend-client", " ")).hasErrors()).isTrue();
    }

    private Jwt token(String tokenUse, String clientId, String subject) {
        return new Jwt(
            "redacted",
            Instant.parse("2026-09-15T00:00:00Z"),
            Instant.parse("2026-09-15T00:05:00Z"),
            Map.of("alg", "RS256"),
            Map.of("token_use", tokenUse, "client_id", clientId, "sub", subject)
        );
    }

    private CognitoProperties properties() {
        return new CognitoProperties(
            URI.create("https://issuer.example/test-pool"),
            URI.create("https://issuer.example/test-pool/.well-known/jwks.json"),
            Set.of("frontend-client"),
            new CognitoProperties.Scopes("clients.read", "clients.write", "internal.access")
        );
    }
}
