package com.scrooge.crm.meetingcopilot.infrastructure.security;

import static org.springframework.security.config.Customizer.withDefaults;

import java.util.List;
import java.util.Objects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Minimal HTTP security for this module: authenticates every {@code /api/**}
 * request and denies everything else except health.
 *
 * <p>Deliberately not the Cognito OAuth2 resource server user-management's
 * {@code SecurityConfig} is - this module has no Cognito wiring yet. The
 * token-validation swap this leaves room for is exactly that shape: a
 * {@code JwtDecoder} and an authentication converter behind this same filter
 * chain, replacing the dev {@link AuthenticationProvider} below with
 * {@code oauth2ResourceServer}.
 *
 * <p><b>DEV/DEMO ONLY, not production auth.</b> {@link #authenticationProvider}
 * accepts any Basic-auth username as the calling Agent's UUID and does not
 * check the password at all. Without it, no real HTTP client could
 * authenticate as any agent at all: Spring Security's one auto-generated
 * user has username {@code "user"}, which is not a UUID, so
 * {@code CallingAgent} would fail parsing it even after a successful login.
 * {@link #corsConfigurationSource} is the same story for the demo page
 * (Part 3 of the Phase 9 plan): permissive, commented, and exactly what the
 * Cognito swap replaces.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    static final String AGENT_AUTHORITY = "AGENT";

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, CorsConfigurationSource corsConfigurationSource) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        // The Precision Ledger frontend shell (Part B) - a public static page,
                        // same as account-mgmt's own accounts.html/account-ui pattern. It carries
                        // no client data itself; every API call it makes still authenticates.
                        .requestMatchers("/", "/index.html", "/copilot/**").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .httpBasic(withDefaults())
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No server-side session and no cookie-carried credential: every
                // request supplies its own credential, so CSRF protection is not
                // needed - the same reasoning as user-management's SecurityConfig.
                .csrf(csrf -> csrf.disable());

        return http.build();
    }

    /**
     * DEV/DEMO ONLY - see the class Javadoc. Spring Boot's default
     * {@code AuthenticationManager} auto-detects any {@link AuthenticationProvider}
     * bean, so {@code httpBasic} uses this one instead of the built-in
     * generated-user provider.
     */
    @Bean
    AuthenticationProvider authenticationProvider() {
        return new AnyUsernameAuthenticationProvider();
    }

    /**
     * DEV/DEMO ONLY - see the class Javadoc. Permits any origin to call
     * {@code /api/**} with an {@code Authorization} header - the demo page
     * is served from a different origin (a Claude Artifact, or a local
     * static file) than this API. No cookies are used, so this does not
     * combine wildcard origins with credentialed requests.
     */
    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of("*"));
        configuration.setAllowedMethods(List.of("GET", "POST", "PATCH", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type"));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }

    /**
     * DEV/DEMO ONLY - see the class Javadoc. Treats any Basic-auth username
     * as a valid principal (the calling Agent's UUID, per {@code CallingAgent})
     * and does not check the password.
     */
    private static final class AnyUsernameAuthenticationProvider implements AuthenticationProvider {

        @Override
        public Authentication authenticate(Authentication authentication) throws AuthenticationException {
            String username = Objects.requireNonNull(authentication.getName(), "username");
            return UsernamePasswordAuthenticationToken.authenticated(
                    username, authentication.getCredentials(), List.of(new SimpleGrantedAuthority(AGENT_AUTHORITY)));
        }

        @Override
        public boolean supports(Class<?> authentication) {
            return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
        }
    }
}
