package com.scrooge.crm.clientrequest.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Instant;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class CognitoAccessTokenValidatorTest {
    private static final String ISSUER = "https://cognito-idp.ap-southeast-1.amazonaws.com/pool";
    private final CognitoAccessTokenValidator validator = new CognitoAccessTokenValidator(ISSUER, Set.of("staff-app"));

    private static Jwt token(Consumer<Jwt.Builder> change) {
        Instant now = Instant.now();
        Jwt.Builder builder = Jwt.withTokenValue("t").header("alg", "RS256")
            .issuer(ISSUER).subject("staff-sub").issuedAt(now.minusSeconds(60)).expiresAt(now.plusSeconds(600))
            .claim("token_use", "access").claim("client_id", "staff-app")
            .claim("origin_jti", "family").claim("auth_time", now.minusSeconds(120).getEpochSecond());
        change.accept(builder);
        return builder.build();
    }

    private boolean accepts(Consumer<Jwt.Builder> change) {
        return !validator.validate(token(change)).hasErrors();
    }

    @Test void acceptsAStaffAccessToken() {
        assertThat(accepts(token -> {})).isTrue();
    }

    @Test void rejectsAnIdToken() {
        assertThat(accepts(token -> token.claim("token_use", "id"))).isFalse();
    }

    @Test void rejectsAnotherAppClientsToken() {
        assertThat(accepts(token -> token.claim("client_id", "other-app"))).isFalse();
    }

    @Test void rejectsAMachineTokenWhichHasNoSignInSession() {
        assertThat(accepts(token -> token.claim("client_id", "staff-app")
            .claims(claims -> { claims.remove("origin_jti"); claims.remove("auth_time"); }))).isFalse();
    }

    @Test void rejectsAMissingAuthTimeOrBlankSubject() {
        assertThat(accepts(token -> token.claims(claims -> claims.remove("auth_time")))).isFalse();
        assertThat(accepts(token -> token.subject(" "))).isFalse();
    }

    @Test void rejectsAWrongIssuerAndAnExpiredToken() {
        assertThat(accepts(token -> token.issuer("https://cognito-idp.ap-southeast-1.amazonaws.com/other"))).isFalse();
        assertThat(accepts(token -> token.issuedAt(Instant.now().minusSeconds(7200)).expiresAt(Instant.now().minusSeconds(3600)))).isFalse();
    }

    @Test void theErrorNamesNoClaim() {
        var result = validator.validate(token(token -> token.claim("client_id", "secret-looking-client")));
        assertThat(result.getErrors()).singleElement().satisfies(error ->
            assertThat(error.getDescription()).isEqualTo("The token is not an accepted Cognito access token"));
    }

    @Test void theDecoderNeedsTheStaffAppClient() {
        assertThatIllegalStateException().isThrownBy(() -> CognitoJwtConfig.decoder(ISSUER, "", " , "));
        assertThat(CognitoJwtConfig.decoder(ISSUER + "/", "", "staff-app")).isNotNull();
    }
}
