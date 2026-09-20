package com.scrooge.crm.meetingcopilot.infrastructure.security;

import static org.springframework.security.config.Customizer.withDefaults;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Minimal HTTP security for this module: authenticates every {@code /api/**}
 * request and denies everything else except health.
 *
 * <p>Deliberately not the Cognito OAuth2 resource server user-management's
 * {@code SecurityConfig} is - this module has no Cognito wiring yet. The
 * token-validation swap this leaves room for is exactly that shape: a
 * {@code JwtDecoder} and an authentication converter behind this same filter
 * chain, replacing {@code httpBasic} with {@code oauth2ResourceServer}.
 *
 * <p>ponytail: with no {@code UserDetailsService} bean, {@code httpBasic}
 * authenticates against Spring Security's one auto-generated user, so every
 * request that gets past it currently shares one identity - it does not yet
 * distinguish real agents. That is exactly the gap the Cognito swap closes;
 * until then, {@code @WithMockUser} is how tests exercise distinct agents.
 * {@code CallingAgent#from} already reads the principal name as a UUID, so
 * no controller code changes when that swap happens.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .httpBasic(withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No server-side session and no cookie-carried credential: every
                // request supplies its own credential, so CSRF protection is not
                // needed - the same reasoning as user-management's SecurityConfig.
                .csrf(csrf -> csrf.disable());

        return http.build();
    }
}
