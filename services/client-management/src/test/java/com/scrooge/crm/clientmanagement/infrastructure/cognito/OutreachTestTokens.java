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
    private static final RSAKey KEY = key();
    private OutreachTestTokens() { }
    public static JwtDecoder decoder(CognitoProperties properties) throws Exception {
        var decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
        decoder.setJwtValidator(CognitoJwtConfig.tokenValidator(properties, Clock.systemUTC()));
        return decoder;
    }
    public static String token() throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer("https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL")
                .subject("outreach-machine").expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("token_use", "access").claim("client_id", "outreach-machine")
                .claim("scope", "client-management/outreach-facts.read").build();
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), claims);
        token.sign(new RSASSASigner(KEY));
        return token.serialize();
    }
    private static RSAKey key() {
        try { return new RSAKeyGenerator(2048).generate(); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
