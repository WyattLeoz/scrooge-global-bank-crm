package com.scrooge.crm.engagementoutreach.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.engagementoutreach.infrastructure.config.SecurityProperties;
import com.scrooge.crm.engagementoutreach.infrastructure.security.SecurityConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Real RS256 access tokens for tests, signed with a throwaway key. Import {@link Config} so the
 * application verifies them with production's validator chain instead of fetching a JWKS.
 */
public final class TestJwt {

    public static final String MAYA = "a1111111-1111-4111-8111-111111111111";
    public static final String BEN = "b2222222-2222-4222-8222-222222222222";
    public static final String NADIA = "c3333333-3333-4333-8333-333333333333";
    public static final String DORA = "e5555555-5555-4555-8555-555555555555";
    public static final String READ = "engagement-outreach/outreach.read";
    public static final String WRITE = "engagement-outreach/outreach.write";

    private static final String ISSUER = "http://127.0.0.1:9099";
    private static final String CLIENT_ID = "scrooge-web-dev";
    private static final RSAKey KEY = generateKey();

    private TestJwt() {
    }

    /** "Bearer ..." for {@code subject} with both outreach scopes. */
    public static String bearer(String subject) {
        return "Bearer " + token(claims -> claims.subject(subject));
    }

    /** A valid Maya access token with both scopes, adjusted by {@code customizer}. */
    public static String token(Consumer<JWTClaimsSet.Builder> customizer) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .subject(MAYA)
                .issuer(ISSUER)
                .claim("client_id", CLIENT_ID)
                .claim("token_use", "access")
                .claim("scope", READ + " " + WRITE)
                .claim("origin_jti", UUID.randomUUID().toString())
                .claim("auth_time", now.getEpochSecond())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(Duration.ofHours(1))))
                .jwtID(UUID.randomUUID().toString());
        customizer.accept(claims);
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
                    claims.build());
            jwt.sign(new RSASSASigner(KEY));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("test-key").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        /** Production's validator chain, verifying against the test key instead of a JWKS URL. */
        @Bean
        @Primary
        JwtDecoder testJwtDecoder(SecurityProperties properties) throws JOSEException {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(SecurityConfig.tokenValidator(properties));
            return decoder;
        }
    }
}
