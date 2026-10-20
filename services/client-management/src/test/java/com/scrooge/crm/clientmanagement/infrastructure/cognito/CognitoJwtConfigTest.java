package com.scrooge.crm.clientmanagement.infrastructure.cognito;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

class CognitoJwtConfigTest {

    private static final Instant NOW = Instant.parse("2026-09-15T00:00:00Z");
    private RSAKey signingKey;
    private NimbusJwtDecoder decoder;

    @BeforeEach
    void setUp() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("accepted-key").generate();
        decoder = NimbusJwtDecoder.withPublicKey(signingKey.toRSAPublicKey())
            .signatureAlgorithm(SignatureAlgorithm.RS256)
            .build();
        decoder.setJwtValidator(CognitoJwtConfig.tokenValidator(
            properties(),
            Clock.fixed(NOW, ZoneOffset.UTC)
        ));
    }

    @Test
    void validSignedAccessTokenIsAccepted() throws Exception {
        assertThatCode(() -> decoder.decode(token(
            signingKey,
            "https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL",
            NOW.plusSeconds(300)
        )))
            .doesNotThrowAnyException();
    }

    @Test
    void invalidSignatureIsRejected() throws Exception {
        RSAKey untrustedKey = new RSAKeyGenerator(2048).keyID("untrusted-key").generate();

        assertThatExceptionOfType(JwtException.class)
            .isThrownBy(() -> decoder.decode(token(
                untrustedKey,
                "https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL",
                NOW.plusSeconds(300)
            )));
    }

    @Test
    void invalidIssuerIsRejected() throws Exception {
        assertThatExceptionOfType(JwtException.class).isThrownBy(() -> decoder.decode(token(
            signingKey,
            "https://cognito-idp.us-west-2.amazonaws.com/us-west-2_OTHER",
            NOW.plusSeconds(300)
        )));
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        assertThatExceptionOfType(JwtException.class)
            .isThrownBy(() -> decoder.decode(token(
                signingKey,
                "https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL",
                NOW.minusSeconds(61)
            )));
    }

    private String token(RSAKey key, String issuer, Instant expiresAt) throws Exception {
        var claims = new JWTClaimsSet.Builder()
            .issuer(issuer)
            .subject("agent-123")
            .issueTime(Date.from(NOW.minusSeconds(120)))
            .expirationTime(Date.from(expiresAt))
            .claim("token_use", "access")
            .claim("client_id", "frontend-client")
            .claim("origin_jti", "refresh-family-123")
            .claim("auth_time", Date.from(NOW.minusSeconds(120)))
            .claim("scope", "client-management/clients.read")
            .build();
        var signedJwt = new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
            claims
        );
        signedJwt.sign(new RSASSASigner(key.toRSAPrivateKey()));
        return signedJwt.serialize();
    }

    private CognitoProperties properties() {
        return new CognitoProperties(
            URI.create("https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL"),
            URI.create("https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL/.well-known/jwks.json"),
            Set.of("frontend-client"),
            new CognitoProperties.Scopes(
                "client-management/clients.read",
                "client-management/clients.write",
                "client-management/internal.access",
                "accounts.read",
                "accounts.write"
            )
        );
    }
}
