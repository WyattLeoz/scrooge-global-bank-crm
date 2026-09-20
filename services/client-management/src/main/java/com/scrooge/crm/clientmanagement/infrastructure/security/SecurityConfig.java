package com.scrooge.crm.clientmanagement.infrastructure.security;

import com.scrooge.crm.clientmanagement.domain.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(
        HttpSecurity http,
        CognitoProperties properties,
        SecurityProblemHandler problemHandler,
        ClientOperationAuthorizationService liveAuthorization
    ) throws Exception {
        String readAuthority = "SCOPE_" + properties.scopes().clientsRead();
        String writeAuthority = "SCOPE_" + properties.scopes().clientsWrite();
        String internalAuthority = "SCOPE_" + properties.scopes().internalAccess();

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
                .requestMatchers(HttpMethod.GET, "/api/**").hasAuthority(readAuthority)
                .requestMatchers("/api/**").hasAuthority(writeAuthority)
                .requestMatchers("/internal/**").hasAuthority(internalAuthority)
                .anyRequest().denyAll()
            )
            .oauth2ResourceServer(oauth2 -> oauth2
                .authenticationEntryPoint(problemHandler)
                .accessDeniedHandler(problemHandler)
                .jwt(jwt -> jwt.jwtAuthenticationConverter(new ActorJwtAuthenticationConverter()))
            )
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(problemHandler)
                .accessDeniedHandler(problemHandler)
            )
            .addFilterAfter(
                new LiveUserAuthorizationFilter(liveAuthorization, problemHandler),
                AuthorizationFilter.class
            )
            .build();
    }
}
