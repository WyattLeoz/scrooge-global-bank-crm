package com.scrooge.crm.clientmanagement.infrastructure.security;

import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalIdentityAuthenticationFilter;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalIdentityCatalog;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

/**
 * Security filter chain for the local-only {@code local-console} profile. It mirrors the production
 * matcher/scoping rules exactly, but authenticates from a named, server-owned preset instead of a
 * Cognito JWT. Everything downstream — the live authorization recheck, mutation rechecks, domain
 * rules and problem responses — is unchanged.
 */
@Configuration
@Profile("local-console")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class LocalConsoleSecurityConfig {

    @Bean
    SecurityFilterChain localConsoleSecurityFilterChain(
        HttpSecurity http,
        CognitoProperties properties,
        SecurityProblemHandler problemHandler,
        ClientOperationAuthorizationService liveAuthorization,
        TransactionReadAuditRecorder transactionReadAudit,
        LocalIdentityCatalog catalog,
        Clock clock
    ) throws Exception {
        String readAuthority = "SCOPE_" + properties.scopes().clientsRead();
        String writeAuthority = "SCOPE_" + properties.scopes().clientsWrite();
        String internalAuthority = "SCOPE_" + properties.scopes().internalAccess();
        String accountsReadAuthority = "SCOPE_" + properties.scopes().accountsRead();
        String accountsWriteAuthority = "SCOPE_" + properties.scopes().accountsWrite();

        return http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(authorize -> authorize
                .requestMatchers(
                    "/swagger-ui.html",
                    "/swagger-ui/**",
                    "/v3/api-docs",
                    "/v3/api-docs/**",
                    "/v3/api-docs.yaml"
                ).permitAll()
                .requestMatchers(
                    "/actuator/health",
                    "/actuator/health/**",
                    "/actuator/info"
                ).permitAll()
                // Local-only tooling. Capability discovery is the bootstrap call and is anonymous;
                // every other support route still requires a valid local identity. These routes
                // exist only in this profile; a normal profile denies them and rejects presets.
                .requestMatchers("/local-validation/v1/capabilities").permitAll()
                .requestMatchers("/local-validation/**").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/transactions/**").hasAuthority(readAuthority)
                .requestMatchers(HttpMethod.GET, "/api/v1/clients/*/transactions").hasAuthority(readAuthority)
                .requestMatchers(HttpMethod.GET, "/api/v1/accounts/*/transactions").hasAuthority(readAuthority)
                .requestMatchers(HttpMethod.GET, "/api/v1/accounts/**").hasAuthority(accountsReadAuthority)
                .requestMatchers(HttpMethod.GET, "/api/v1/clients/*/accounts").hasAuthority(accountsReadAuthority)
                .requestMatchers("/api/v1/accounts/**").hasAuthority(accountsWriteAuthority)
                .requestMatchers(HttpMethod.POST, "/api/v1/accounts").hasAuthority(accountsWriteAuthority)
                .requestMatchers(HttpMethod.GET, "/api/v1/public/onboarding/*").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/public/onboarding/*/documents").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/**").hasAuthority(readAuthority)
                .requestMatchers("/api/**").hasAuthority(writeAuthority)
                .requestMatchers("/internal/**").hasAuthority(internalAuthority)
                .anyRequest().denyAll()
            )
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(problemHandler)
                .accessDeniedHandler(problemHandler)
            )
            .addFilterBefore(
                new LocalIdentityAuthenticationFilter(catalog, problemHandler, clock),
                AuthorizationFilter.class
            )
            .addFilterAfter(
                new LiveUserAuthorizationFilter(liveAuthorization, problemHandler, transactionReadAudit),
                AuthorizationFilter.class
            )
            .build();
    }
}
