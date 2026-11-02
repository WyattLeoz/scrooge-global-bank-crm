package com.scrooge.crm.clientrequest.infrastructure.security;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * The Cognito access-token decoder, built here because Spring Boot's issuer setting checks only the
 * signature, issuer and expiry. Present whenever an issuer is configured; every profile but
 * {@code local} requires it ({@link ResourceServerSecurityConfig}), so a deployed service without it
 * does not start. Keys come from the JWKS on first use, so nothing is fetched at startup.
 */
@Configuration
public class CognitoJwtConfig {

    @Bean
    @ConditionalOnExpression("!'${crm.cognito.issuer-uri:}'.isBlank()")
    JwtDecoder cognitoJwtDecoder(
        @Value("${crm.cognito.issuer-uri}") String issuer,
        @Value("${crm.cognito.jwk-set-uri:}") String jwkSetUri,
        @Value("${crm.cognito.allowed-client-ids:}") String allowedClientIds) {
        return decoder(issuer, jwkSetUri, allowedClientIds);
    }

    static JwtDecoder decoder(String issuer, String jwkSetUri, String allowedClientIds) {
        String trimmedIssuer = issuer.strip().replaceAll("/+$", "");
        Set<String> clients = Arrays.stream(allowedClientIds == null ? new String[0] : allowedClientIds.split(","))
            .map(String::strip).filter(id -> !id.isEmpty()).collect(Collectors.toUnmodifiableSet());
        if (clients.isEmpty()) {
            throw new IllegalStateException("crm.cognito.allowed-client-ids must name the staff app client");
        }
        String keys = jwkSetUri == null || jwkSetUri.isBlank() ? trimmedIssuer + "/.well-known/jwks.json" : jwkSetUri.strip();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(keys).jwsAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(new CognitoAccessTokenValidator(trimmedIssuer, clients));
        return decoder;
    }
}
