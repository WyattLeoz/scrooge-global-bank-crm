package com.scrooge.crm.clientmanagement.infrastructure.cognito;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Local asymmetric signatures with the exact production validator chain, never mock authentication. */
public final class OutreachTestTokens {
    public static final String MACHINE = "outreach-machine";
    private static final RSAKey KEY = key();
    private OutreachTestTokens() { }
    public static JwtDecoder decoder(CognitoProperties properties) throws Exception {
        var decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
        decoder.setJwtValidator(CognitoJwtConfig.tokenValidator(properties, Clock.systemUTC()));
        return decoder;
    }
    /** The Outreach machine identity's client-credentials token: no human session claims. */
    public static String machineToken(String scope) throws Exception {
        return sign(claims(MACHINE, scope).build());
    }
    /** Another registered caller's token, carrying the session claims required of non-Outreach callers. */
    public static String callerToken(String clientId, String scope) throws Exception {
        return sign(claims(clientId, scope).claim("origin_jti", "test-family")
                .claim("auth_time", Instant.now().getEpochSecond()).build());
    }
    private static JWTClaimsSet.Builder claims(String clientId, String scope) {
        return new JWTClaimsSet.Builder().issuer("https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL")
                .subject(clientId).expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("token_use", "access").claim("client_id", clientId).claim("scope", scope);
    }
    private static String sign(JWTClaimsSet claims) throws Exception {
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), claims);
        token.sign(new RSASSASigner(KEY));
        return token.serialize();
    }
    private static RSAKey key() {
        try { return new RSAKeyGenerator(2048).generate(); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
