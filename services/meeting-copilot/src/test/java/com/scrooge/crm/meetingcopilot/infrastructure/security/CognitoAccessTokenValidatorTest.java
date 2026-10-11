package com.scrooge.crm.meetingcopilot.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Allow and deny for what the CRM's Cognito pool may present to this service.
 * Signature, issuer and expiry are Spring's own validators' job (see
 * {@link SecurityConfig#jwtDecoder}); this is the Cognito-specific part.
 */
class CognitoAccessTokenValidatorTest {

    private static final String APP_CLIENT = "test-app-client";

    private final CognitoAccessTokenValidator validator = new CognitoAccessTokenValidator(List.of(APP_CLIENT));

    private static Jwt.Builder accessToken() {
        return Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .claim("token_use", "access")
                .claim("client_id", APP_CLIENT)
                .subject(UUID.randomUUID().toString());
    }

    private OAuth2TokenValidatorResult validate(Jwt.Builder token) {
        return validator.validate(token.build());
    }

    @Test
    void anAccessTokenForAnAllowedAppClientWithAUuidSubjectIsAccepted() {
        assertThat(validate(accessToken()).hasErrors()).isFalse();
    }

    @Test
    void anIdTokenIsRejectedEvenFromTheRightAppClient() {
        assertThat(validate(accessToken().claim("token_use", "id")).hasErrors()).isTrue();
    }

    @Test
    void aTokenForAnAppClientThatIsNotAllowedIsRejected() {
        assertThat(validate(accessToken().claim("client_id", "someone-elses-app-client")).hasErrors()).isTrue();
    }

    @Test
    void aTokenWithoutAClientIdIsRejected() {
        assertThat(validate(accessToken().claims(claims -> claims.remove("client_id"))).hasErrors()).isTrue();
    }

    @Test
    void aTokenWhoseSubjectCannotNameAnAgentIsRejectedHereRatherThanFailingLater() {
        assertThat(validate(accessToken().subject("not-a-uuid")).hasErrors()).isTrue();
        assertThat(validate(accessToken().claims(claims -> claims.remove("sub"))).hasErrors()).isTrue();
    }
}
