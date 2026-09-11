package com.scrooge.crm.usermanagement.infrastructure.security;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/**
 * HTTP security for the service.
 *
 * <p>This is an OAuth2 <em>resource server</em>: it validates tokens and never
 * issues them. Credential handling and MFA stay with Cognito.
 *
 * <p>The load balancer performs no authentication. Its Cognito integration is a
 * cookie-driven redirect flow that never inspects the Authorization header and
 * requires a confidential client, so it is incompatible with a browser client
 * holding its own tokens. The ALB forwards; this filter chain decides.
 *
 * <p>Passing this chain is necessary but never sufficient. It proves the token
 * is well-formed, correctly signed, unexpired and from the right issuer — none
 * of which detects revocation, a disabled account or an expired session, because
 * Cognito enforces revocation only at its own endpoints. Every protected
 * operation must additionally consult the authoritative state check.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(ServiceAuthProperties.class)
public class SecurityConfig {

    private final ServiceAuthProperties serviceAuth;

    public SecurityConfig(ServiceAuthProperties serviceAuth) {
        this.serviceAuth = serviceAuth;
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        // Restricted health-check exception. Reports liveness and
                        // readiness only; details are suppressed so an
                        // unauthenticated caller learns nothing about dependencies.
                        .requestMatchers("/actuator/health", "/actuator/health/**")
                        .permitAll()

                        // Service-to-service only. Requires a machine-to-machine
                        // token carrying the dedicated scope, so an end user's
                        // token can never satisfy it however it is obtained.
                        .requestMatchers("/internal/**")
                        .hasAuthority("SCOPE_" + serviceAuth.internalScope())

                        .anyRequest().authenticated())

                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))

                // No server-side HTTP session and no auth cookie. Every request
                // carries its own bearer token.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                // CSRF protection is not required by this design and is disabled
                // deliberately, not by oversight: the browser sends a bearer token
                // it must read from script, never an ambiently-attached cookie, so
                // a cross-site request cannot borrow the caller's credentials. If
                // the frontend ever moves to cookie-carried sessions, CSRF
                // protection becomes mandatory and this line must change with it.
                .csrf(csrf -> csrf.disable())

                // 401 rather than a redirect to a login page. This service has no
                // interactive login; the frontend drives Cognito directly.
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));

        return http.build();
    }
}
