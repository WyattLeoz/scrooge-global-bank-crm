package com.scrooge.crm.documentverification.config;

import com.scrooge.crm.documentverification.api.ApiFailure;
import com.scrooge.crm.documentverification.application.Ports;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/** Explicit single-tester authentication with real AWS adapters and no CRM dependencies. */
@Configuration @Profile("tester")
public class TesterConfiguration {
    static final String USERNAME = "document-tester";
    private static final String AUTHORITY = "ROLE_DOCUMENT_TESTER";
    private static final Set<String> ACTIONS = Set.of("SUBMIT_DOCUMENT_ANALYSIS", "READ_DOCUMENT_ANALYSIS");

    public TesterConfiguration(Environment environment) {
        if (environment.matchesProfiles("dev"))
            throw new IllegalArgumentException("Do not combine tester and dev profiles: tester requires real AWS adapters");
    }

    @Bean
    InMemoryUserDetailsManager testerUser(@Value("${DOCUMENT_TESTER_PASSWORD}") String password) {
        if (password.length() < 20 || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new IllegalArgumentException("Tester password must have at least 20 characters and at most 72 UTF-8 bytes");
        return new InMemoryUserDetailsManager(User.withUsername(USERNAME)
            .password("{bcrypt}" + new BCryptPasswordEncoder().encode(password))
            .authorities(AUTHORITY).build());
    }

    @Bean
    Ports.Access testerAccess(@Value("${DOCUMENT_TESTER_CLIENT_ID}") UUID allowedClient,
            @Value("${DOCUMENT_TESTER_ACTOR_ID:00000000-0000-0000-0000-000000000001}") UUID actor) {
        java.util.Objects.requireNonNull(allowedClient, "Tester client ID is required");
        java.util.Objects.requireNonNull(actor, "Tester actor ID is required");
        return (authentication, client, action) -> {
            if (authentication == null || !authentication.isAuthenticated()
                    || !USERNAME.equals(authentication.getName())
                    || authentication.getAuthorities().stream().noneMatch(a -> AUTHORITY.equals(a.getAuthority())))
                throw new ApiFailure(401, "Tester authentication required");
            if (!allowedClient.equals(client) || action == null || !ACTIONS.contains(action))
                throw new ApiFailure(403, "Request is outside the configured tester scope");
            return actor;
        };
    }

    @Bean
    SecurityFilterChain testerSecurity(HttpSecurity http) throws Exception {
        return http.csrf(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(e -> e.authenticationEntryPoint((request,response,error) -> problem(response, 401))
                .accessDeniedHandler((request,response,error) -> problem(response, 403)))
            .authorizeHttpRequests(a -> a.requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .anyRequest().authenticated())
            .httpBasic(b -> b.authenticationEntryPoint((request,response,error) -> problem(response, 401))).build();
    }

    private static void problem(HttpServletResponse response, int status) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setHeader("Cache-Control", "no-store");
        if (status == 401) response.setHeader("WWW-Authenticate", "Basic realm=\"Document Verification Tester\"");
        response.getWriter().write("{\"status\":" + status + ",\"title\":\""
            + (status == 401 ? "Unauthorized" : "Forbidden") + "\"}");
    }
}
