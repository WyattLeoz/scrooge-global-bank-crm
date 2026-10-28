package com.scrooge.crm.clientmanagement.infrastructure.security;

import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

@Configuration
@Profile("!local-console")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(
        HttpSecurity http,
        CognitoProperties properties,
        SecurityProblemHandler problemHandler,
        ClientOperationAuthorizationService liveAuthorization,
        TransactionReadAuditRecorder transactionReadAudit,
        @org.springframework.beans.factory.annotation.Value("${crm.user-management.legal-entity-id}") String legalEntityId
    ) throws Exception {
        String readAuthority = "SCOPE_" + properties.scopes().clientsRead();
        String writeAuthority = "SCOPE_" + properties.scopes().clientsWrite();
        String internalAuthority = "SCOPE_" + properties.scopes().internalAccess();
        // Consolidation: the frozen Account routes keep their canonical accounts.read /
        // accounts.write authorities, carried verbatim so existing Account tokens authorize the
        // routes now served by Client Management.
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
                    "/actuator/info",
                    "/actuator/metrics",
                    "/actuator/metrics/**",
                    "/actuator/prometheus"
                ).permitAll()
                // Transaction reads use the existing clients.read scope. These matchers must precede
                // the Account matchers so `/api/v1/accounts/{id}/transactions` is not captured by
                // the accounts.read route. No transaction write route exists.
                .requestMatchers(HttpMethod.GET, "/api/v1/transactions/**").hasAuthority(readAuthority)
                .requestMatchers(HttpMethod.GET, "/api/v1/clients/*/transactions").hasAuthority(readAuthority)
                .requestMatchers(HttpMethod.GET, "/api/v1/accounts/*/transactions").hasAuthority(readAuthority)
                // Frozen Account routes keep their canonical accounts.read / accounts.write
                // authorities; specific method matchers precede the generic client scopes.
                .requestMatchers(HttpMethod.GET, "/api/v1/accounts/**").hasAuthority(accountsReadAuthority)
                .requestMatchers(HttpMethod.GET, "/api/v1/clients/*/accounts").hasAuthority(accountsReadAuthority)
                .requestMatchers("/api/v1/accounts/**").hasAuthority(accountsWriteAuthority)
                .requestMatchers(HttpMethod.POST, "/api/v1/accounts").hasAuthority(accountsWriteAuthority)
                .requestMatchers(HttpMethod.GET, "/api/v1/public/onboarding/*").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/public/onboarding/*/documents").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/**").hasAuthority(readAuthority)
                .requestMatchers("/api/**").hasAuthority(writeAuthority)
                .requestMatchers("/internal/v1/outreach-client-snapshots",
                    "/internal/v1/outreach-client-snapshots/**")
                    .hasAuthority("SCOPE_" + com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshotService.FACTS_SCOPE)
                .requestMatchers("/internal/v1/promotion-transitions/**").authenticated()
                .requestMatchers("/internal/**").hasAuthority(internalAuthority)
                .anyRequest().denyAll()
            )
            .oauth2ResourceServer(oauth2 -> oauth2
                .authenticationEntryPoint(problemHandler)
                .accessDeniedHandler(problemHandler)
                .jwt(jwt -> jwt.jwtAuthenticationConverter(new ActorJwtAuthenticationConverter(properties, legalEntityId)))
            )
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(problemHandler)
                .accessDeniedHandler(problemHandler)
            )
            .addFilterBefore(new OutreachMachineBoundaryFilter(problemHandler), AuthorizationFilter.class)
            .addFilterAfter(
                new LiveUserAuthorizationFilter(liveAuthorization, problemHandler, transactionReadAudit),
                AuthorizationFilter.class
            )
            .build();
    }
}
