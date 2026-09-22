package com.scrooge.crm.usermanagement.infrastructure.security;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.http.HttpMethod;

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
 * <p>Two caller kinds, two surfaces, and nothing crosses between them:
 * <ul>
 *   <li>{@code /api/**} admits only a CRM user's access token from the public app client, and
 *       only once {@link CurrentStateAuthorizationFilter} has confirmed current session and
 *       account state - except onboarding completion and logout, which still require a CRM user
 *       token here but apply their own narrow current-state rules;</li>
 *   <li>{@code /internal/**} admits only a configured machine client's access token that also
 *       carries the internal scope;</li>
 *   <li>everything else except health is denied, authenticated or not.</li>
 * </ul>
 *
 * <p>Passing this chain is necessary but never sufficient. It proves the token
 * is well-formed, correctly signed, unexpired, from the right issuer and client — none
 * of which detects revocation, a disabled account or an expired session, because
 * Cognito enforces revocation only at its own endpoints. Every protected
 * operation must additionally consult the authoritative state check.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(ServiceAuthProperties.class)
public class SecurityConfig {

    public static final String AUDIT_WRITE_SCOPE = "user-management/audit-events.write";
    public static final String AUDIT_READ_SCOPE = "user-management/audit-events.read";

    private final ServiceAuthProperties serviceAuth;
    private final AuthorizationCheckService authorizationChecks;

    public SecurityConfig(ServiceAuthProperties serviceAuth, AuthorizationCheckService authorizationChecks) {
        this.serviceAuth = serviceAuth;
        this.authorizationChecks = authorizationChecks;
    }

    /**
     * Built here rather than by Spring Boot's resource-server properties, which cannot express
     * Cognito's {@code client_id} and {@code token_use} rules.
     *
     * <p>From the JWKS location rather than issuer discovery, so nothing is fetched at startup:
     * the key set is retrieved on first use and cached, with rotation handled by Spring Security.
     * Caching signing keys is permitted; caching authorisation decisions is not.
     */
    @Bean
    JwtDecoder jwtDecoder() {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(serviceAuth.jwkSetUri().toString()).build();
        decoder.setJwtValidator(CognitoAccessTokenValidator.forProperties(serviceAuth));
        return decoder;
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {
        SecurityProblemResponses problems = new SecurityProblemResponses();

        http
                .authorizeHttpRequests(auth -> auth
                        // Restricted health-check exception. Reports liveness and
                        // readiness only; details are suppressed so an
                        // unauthenticated caller learns nothing about dependencies.
                        .requestMatchers("/actuator/health", "/actuator/health/**")
                        .permitAll()

                        // Password-reset initiation and completion are deliberately public but
                        // only at their exact POST paths. The current-state filter makes the
                        // same raw-path decision, so encoded or suffixed variants are never
                        // widened accidentally.
                        .requestMatchers(HttpMethod.POST, "/api/v1/password-reset-requests",
                                "/api/v1/password-reset-completions")
                        .permitAll()

                        .requestMatchers(HttpMethod.POST, "/internal/v1/audit-events")
                        .hasAllAuthorities(
                                CognitoAuthenticationConverter.SERVICE_CALLER,
                                "SCOPE_" + AUDIT_WRITE_SCOPE)

                        // The contract's only audit read route; it must not fall through to /internal/**.
                        .requestMatchers(HttpMethod.GET, "/internal/v1/clients/*/audit-events")
                        .hasAllAuthorities(
                                CognitoAuthenticationConverter.SERVICE_CALLER,
                                "SCOPE_" + AUDIT_READ_SCOPE)

                        // Service-to-service only. Both authorities are required: the
                        // scope alone is not enough, so even a human token that somehow
                        // carried it could not reach an internal endpoint.
                        .requestMatchers("/internal/**")
                        .hasAllAuthorities(
                                CognitoAuthenticationConverter.SERVICE_CALLER,
                                "SCOPE_" + serviceAuth.internalScope())

                        // CRM users only. A machine token carries no user and must never
                        // act as one. Role, status and session are checked per operation
                        // against Aurora, not here.
                        .requestMatchers("/api/**")
                        .hasAuthority(CognitoAuthenticationConverter.HUMAN_CALLER)

                        // Zero Trust default: a path outside the declared surfaces is
                        // refused even to a valid caller.
                        .anyRequest().denyAll())

                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(new CognitoAuthenticationConverter(serviceAuth)))
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems))

                // A valid CRM user token is not yet access: every /api/** request must pass the
                // current-state check before any controller runs.
                .addFilterAfter(new CurrentStateAuthorizationFilter(authorizationChecks, problems),
                        BearerTokenAuthenticationFilter.class)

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

                // Problem Details rather than a redirect to a login page or a bare
                // status. This service has no interactive login; the frontend drives
                // Cognito directly.
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems));

        return http.build();
    }
}
