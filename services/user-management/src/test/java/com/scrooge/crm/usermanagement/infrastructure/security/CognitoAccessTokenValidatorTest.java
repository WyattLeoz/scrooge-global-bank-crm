package com.scrooge.crm.usermanagement.infrastructure.security;

import static com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthFixtures.CLIENT_SERVICE_CLIENT;
import static com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthFixtures.HUMAN_CLIENT;
import static com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthFixtures.INTERNAL_SCOPE;
import static com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthFixtures.ISSUER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * The decoder's full validation chain against really signed tokens.
 *
 * <p>Tokens are signed with a locally generated RSA key and decoded by a {@link NimbusJwtDecoder}
 * carrying exactly the validator chain production uses. That makes this evidence of the claim
 * rules - token type, client, issuer, expiry, session claims - and of signature checking. It is
 * <b>not</b> evidence about real Cognito tokens, JWKS retrieval or key rotation; those need
 * deployed-token checks.
 *
 * <p>Token times use the system clock because {@code JwtTimestampValidator} does; that is test
 * setup, not service code.
 */
class CognitoAccessTokenValidatorTest {

    private static final RSAKey SIGNING_KEY = generateKey("signing-key");
    private static final RSAKey FOREIGN_KEY = generateKey("foreign-key");

    private final JwtDecoder decoder = decoder();

    @Test
    void signedOutreachMachineTokenIsOptInWithoutHumanSessionClaims() throws Exception {
        var clients = new java.util.EnumMap<>(ServiceAuthFixtures.machineClients());
        clients.put(com.scrooge.crm.usermanagement.domain.bootstrap.CallingService.OUTREACH_SERVICE, "outreach");
        var auth = new ServiceAuthProperties(java.net.URI.create(ISSUER), HUMAN_CLIENT, INTERNAL_SCOPE, clients);
        var configured = NimbusJwtDecoder.withPublicKey(SIGNING_KEY.toRSAPublicKey()).build();
        configured.setJwtValidator(CognitoAccessTokenValidator.forProperties(auth));
        String token = sign(machineAccessToken().claim("client_id", "outreach"));
        assertThat(configured.decode(token).getClaimAsString("client_id")).isEqualTo("outreach");
        assertRejected(token);
    }

    private static RSAKey generateKey(String keyId) {
        try {
            return new RSAKeyGenerator(2048).keyID(keyId).generate();
        } catch (JOSEException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static JwtDecoder decoder() {
        try {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(SIGNING_KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(CognitoAccessTokenValidator.forProperties(ServiceAuthFixtures.properties()));
            return decoder;
        } catch (JOSEException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Deliberately no {@code typ} header, matching Cognito. */
    private static String sign(RSAKey key, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String sign(JWTClaimsSet.Builder claims) {
        return sign(SIGNING_KEY, claims.build());
    }

    /** The shape of a Cognito access token from the public app client, with no {@code aud}. */
    private static JWTClaimsSet.Builder humanAccessToken() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject("user-sub-1")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(Duration.ofHours(1))))
                .jwtID(UUID.randomUUID().toString())
                .claim("token_use", "access")
                .claim("client_id", HUMAN_CLIENT)
                .claim("origin_jti", "family-1")
                .claim("auth_time", now.minusSeconds(60).getEpochSecond())
                .claim("scope", "openid email");
    }

    /** The shape of a Cognito client-credentials token: no user, no session claims. */
    private static JWTClaimsSet.Builder machineAccessToken() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(CLIENT_SERVICE_CLIENT)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(Duration.ofHours(1))))
                .jwtID(UUID.randomUUID().toString())
                .claim("token_use", "access")
                .claim("client_id", CLIENT_SERVICE_CLIENT)
                .claim("scope", INTERNAL_SCOPE);
    }

    private void assertRejected(String token) {
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    @Nested
    class Accepted {

        @Test
        void aHumanAccessTokenFromThePublicClient() {
            Jwt decoded = decoder.decode(sign(humanAccessToken()));

            assertThat(decoded.getClaimAsString("client_id")).isEqualTo(HUMAN_CLIENT);
        }

        @Test
        void aMachineAccessTokenFromAConfiguredClientWithoutSessionClaims() {
            Jwt decoded = decoder.decode(sign(machineAccessToken()));

            assertThat(decoded.getClaimAsString("client_id")).isEqualTo(CLIENT_SERVICE_CLIENT);
        }

        @Test
        void anAccessTokenWithNoAudience() {
            // Cognito access tokens carry no aud unless resource binding was requested.
            Jwt decoded = decoder.decode(sign(humanAccessToken()));

            assertThat(decoded.getAudience()).isNullOrEmpty();
        }
    }

    @Nested
    class Rejected {

        @Test
        void anIdTokenPresentedAsAnAccessToken() {
            // An ID token names its client in aud, not client_id, and says token_use=id.
            assertRejected(sign(humanAccessToken()
                    .claim("token_use", "id")
                    .claim("client_id", null)
                    .audience(HUMAN_CLIENT)));
        }

        @Test
        void anIdTokenThatAlsoCarriesTheHumanClientId() {
            assertRejected(sign(humanAccessToken().claim("token_use", "id")));
        }

        @Test
        void aTokenWithNoClientId() {
            assertRejected(sign(humanAccessToken().claim("client_id", null)));
        }

        @Test
        void aTokenFromAnUnconfiguredClient() {
            assertRejected(sign(machineAccessToken().claim("client_id", "some-other-client")));
        }

        @Test
        void aTokenFromAnotherIssuer() {
            assertRejected(sign(humanAccessToken()
                    .issuer("https://cognito-idp.ap-southeast-1.amazonaws.com/ap-southeast-1_OtherPool")));
        }

        @Test
        void anExpiredToken() {
            Instant twoHoursAgo = Instant.now().minus(Duration.ofHours(2));
            assertRejected(sign(humanAccessToken()
                    .issueTime(Date.from(twoHoursAgo))
                    .expirationTime(Date.from(twoHoursAgo.plus(Duration.ofHours(1))))));
        }

        @Test
        void aTokenWithNoExpiry() {
            assertRejected(sign(humanAccessToken().expirationTime(null)));
        }

        @Test
        void aHumanTokenWithoutItsRefreshFamily() {
            assertRejected(sign(humanAccessToken().claim("origin_jti", null)));
        }

        @Test
        void aHumanTokenWithoutItsOriginalAuthenticationTime() {
            assertRejected(sign(humanAccessToken().claim("auth_time", null)));
        }

        @Test
        void aTokenSignedByAnotherKey() {
            assertThatThrownBy(() -> decoder.decode(sign(FOREIGN_KEY, humanAccessToken().build())))
                    .isInstanceOf(BadJwtException.class);
        }

        @Test
        void withoutEchoingTheTokenOrItsClaimValues() {
            String token = sign(machineAccessToken().claim("client_id", "unexpected-client-value"));

            assertThatThrownBy(() -> decoder.decode(token))
                    .isInstanceOf(JwtValidationException.class)
                    .satisfies(rejection -> assertThat(rejection.getMessage())
                            .doesNotContain("unexpected-client-value")
                            .doesNotContain(token));
        }
    }
}
