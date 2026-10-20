package com.scrooge.crm.meetingcopilot.infrastructure.security;

import com.scrooge.crm.meetingcopilot.infrastructure.config.CognitoProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * HTTP security for this module: every {@code /api/**} request must carry a
 * valid Cognito access token, health is open, everything else is denied.
 * The same shape as client-management's {@code SecurityConfig}, minus its
 * scope and live-user checks: this module has no scope of its own (a caller
 * can only reach their own meetings, and every CRM read re-checks the Agent's
 * role and ownership at the CRM service itself).
 *
 * <p>The calling Agent is the token's {@code sub} - see {@code CallingAgent}.
 * Nothing here reads a secret: tokens are verified against the pool's public
 * key set, so connecting to a real pool is configuration only
 * ({@link CognitoProperties}).
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(CognitoProperties.class)
public class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JwtDecoder jwtDecoder, StaffReadGuard staffGuard) throws Exception {
        staffGuard.configure(http);
        http.authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        // The one unauthenticated API route: a provider's OAuth redirect is a browser navigation and
                        // carries no bearer token. It does nothing unless the one-time state, the binding cookie and
                        // the PKCE verifier all line up (see ConnectorController / ConnectorConnectionService).
                        .requestMatchers(HttpMethod.GET, "/api/v1/connectors/*/callback").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.decoder(jwtDecoder)))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No server-side session and no cookie-carried credential: every request supplies
                // its own bearer token, so CSRF protection is not needed - the same reasoning as
                // user-management's and client-management's SecurityConfig.
                .csrf(csrf -> csrf.disable());

        return http.build();
    }

    /**
     * Verifies the signature against the pool's JWKS, then the issuer, expiry
     * and Cognito-specific claims. The key set is fetched lazily on the first
     * token, so the service starts without reaching the pool.
     */
    @Bean
    JwtDecoder jwtDecoder(CognitoProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri()).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(properties.issuerUri()),
                new CognitoAccessTokenValidator(properties.allowedClientIds())));
        return decoder;
    }
}
