package com.scrooge.crm.engagementoutreach.infrastructure.security;

import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationPort;
import com.scrooge.crm.engagementoutreach.infrastructure.config.SecurityProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

/**
 * Every {@code /api/**} request passes, in order:
 * <ol>
 *   <li>Cognito access-token validation (signature, issuer, expiry, {@link CognitoAccessTokenValidator});</li>
 *   <li>the scope check: reads need the read scope, anything else the write scope;</li>
 *   <li>{@link CallerAuthorizationFilter}: a fresh, fail-closed user check through {@link AuthorizationPort}.</li>
 * </ol>
 * Health is open; everything else is denied. Stateless with no cookie credential, so CSRF
 * protection is not needed (same reasoning as the other services).
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JwtDecoder jwtDecoder, SecurityProperties properties,
            SecurityProblemHandler problems, AuthorizationPort authorization) throws Exception {
        String readAuthority = "SCOPE_" + properties.readScope();
        String writeAuthority = "SCOPE_" + properties.writeScope();

        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/**").hasAuthority(readAuthority)
                        .requestMatchers("/api/**").hasAuthority(writeAuthority)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems)
                        .jwt(jwt -> jwt.decoder(jwtDecoder)))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems))
                .addFilterAfter(new CallerAuthorizationFilter(authorization, problems), AuthorizationFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .build();
    }

    /**
     * Verifies tokens against the pool's JWKS. The key set is fetched on the first token, so the
     * service starts without reaching the pool.
     */
    @Bean
    JwtDecoder jwtDecoder(SecurityProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri()).build();
        decoder.setJwtValidator(tokenValidator(properties));
        return decoder;
    }

    /** The full validation chain, shared with tests that sign their own tokens. */
    public static OAuth2TokenValidator<Jwt> tokenValidator(SecurityProperties properties) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(properties.issuerUri()),
                new CognitoAccessTokenValidator(properties.allowedClientIds()));
    }
}
