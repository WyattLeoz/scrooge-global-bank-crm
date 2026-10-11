package com.scrooge.crm.documentverification.config;

import java.util.List;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {
    private HttpSecurity common(HttpSecurity http) throws Exception {
        return http.csrf(c -> c.disable()).sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(e -> e.authenticationEntryPoint((request,response,error) -> problem(response,401))
                .accessDeniedHandler((request,response,error) -> problem(response,403)))
            .authorizeHttpRequests(a -> a.requestMatchers("/actuator/health", "/actuator/health/**").permitAll().anyRequest().authenticated());
    }
    @Bean @Profile("!dev & !tester")
    SecurityFilterChain production(HttpSecurity http) throws Exception {
        return common(http).oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults())
            .authenticationEntryPoint((request,response,error) -> problem(response,401))
            .accessDeniedHandler((request,response,error) -> problem(response,403))).build();
    }
    @Bean @Profile("!dev & !tester")
    JwtDecoder decoder(@Value("${DOCUMENT_JWT_ISSUER}") String issuer,
                       @Value("${DOCUMENT_JWT_CLIENT_IDS}") List<String> clientIds) {
        var decoder = JwtDecoders.<NimbusJwtDecoder>fromIssuerLocation(issuer);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer), jwt -> {
            boolean valid = "access".equals(jwt.getClaimAsString("token_use"))
                && clientIds.contains(jwt.getClaimAsString("client_id"));
            return valid ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(
                new OAuth2Error("invalid_token", "Expected permitted access token", null));
        }));
        return decoder;
    }
    @Bean @Profile("dev")
    InMemoryUserDetailsManager localUser(@Value("${DOCUMENT_DEV_PASSWORD}") String password) {
        if (password.length() < 12) throw new IllegalArgumentException("Use a local password of at least 12 characters");
        return new InMemoryUserDetailsManager(User.withUsername("local-reviewer").password("{noop}" + password).roles("DEVELOPMENT").build());
    }
    @Bean @Profile("dev")
    SecurityFilterChain development(HttpSecurity http) throws Exception {
        return common(http).httpBasic(b -> b.authenticationEntryPoint((request,response,error) -> problem(response,401))).build();
    }
    private static void problem(HttpServletResponse response, int status) throws java.io.IOException {
        response.setStatus(status); response.setContentType("application/problem+json");
        response.setHeader("Cache-Control","no-store");
        if (status==401) response.setHeader("WWW-Authenticate","Bearer");
        response.getWriter().write("{\"status\":"+status+",\"title\":\""+(status==401 ? "Unauthorized" : "Forbidden")+"\"}");
    }
}
