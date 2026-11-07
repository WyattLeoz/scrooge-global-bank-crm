package com.scrooge.crm.clientmanagement.infrastructure.cognito;

import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import java.time.Clock;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** The production decoder and validator chain against a local JWK set, fetched on first use as in AWS. */
public final class JwkSetTestDecoder {
    private JwkSetTestDecoder() { }

    public static JwtDecoder forJwkSet(String jwkSetUri, CognitoProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
            .jwsAlgorithm(SignatureAlgorithm.RS256)
            .build();
        decoder.setJwtValidator(CognitoJwtConfig.tokenValidator(properties, Clock.systemUTC()));
        return decoder;
    }
}
