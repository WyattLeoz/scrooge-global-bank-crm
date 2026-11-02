package com.scrooge.crm.clientrequest.infrastructure.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Every non-local profile: a staff member's Cognito access token from this app is required
 * ({@link CognitoAccessTokenValidator}), and its subject is the agent id.
 */
@Configuration
@Profile("!local")
public class ResourceServerSecurityConfig {

    @Bean
    SecurityFilterChain resourceServerFilterChain(HttpSecurity http, StaffReadGuard staffGuard, JwtDecoder cognitoJwtDecoder,
        UserManagementAuthorizationClient users) throws Exception {
        users.requireConfigured();
        staffGuard.configure(http);
        return http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/v1/mailbox/callback", "/api/v1/mailbox/meeting-sources/calendar/callback").permitAll()
                .requestMatchers("/actuator/health/**").permitAll()
                .anyRequest().authenticated())
            .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.decoder(cognitoJwtDecoder)))
            .build();
    }
}