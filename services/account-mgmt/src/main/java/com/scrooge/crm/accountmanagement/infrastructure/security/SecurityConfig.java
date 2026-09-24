package com.scrooge.crm.accountmanagement.infrastructure.security;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableMethodSecurity
@Profile("!local")
public class SecurityConfig {
	@Bean
	SecurityFilterChain chain(HttpSecurity http, @Value("${crm.security.client-id}") String humanClientId,
			@Value("${crm.security.client-management-client-id}") String clientManagementClientId) throws Exception {
		return http.csrf(c -> c.disable())
				.authorizeHttpRequests(a -> a.requestMatchers("/actuator/health/**", "/accounts.html", "/account-ui/**")
						.permitAll().requestMatchers("/internal/**").access((authentication, context) -> {
							var current = authentication.get();
							boolean allowed = current.getPrincipal() instanceof Jwt jwt
									&& clientManagementClientId.equals(jwt.getClaimAsString("client_id"))
									&& current.getAuthorities().stream().anyMatch(authority -> authority.getAuthority()
											.equals("SCOPE_account-management/internal.access"));
							return new AuthorizationDecision(allowed);
						}).anyRequest().access((authentication, context) -> {
							var current = authentication.get();
							boolean allowed = current.getPrincipal() instanceof Jwt jwt
									&& humanClientId.equals(jwt.getClaimAsString("client_id"));
							return new AuthorizationDecision(allowed);
						}))
				.oauth2ResourceServer(o -> o.jwt(j -> {
				})).build();
	}

	@Bean
	JwtDecoder decoder(@Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
			@Value("${crm.security.client-id}") String clientId,
			@Value("${crm.security.client-management-client-id}") String clientManagementClientId) {
		var d = (NimbusJwtDecoder) JwtDecoders.fromIssuerLocation(issuer);
		OAuth2TokenValidator<Jwt> defaults = JwtValidators.createDefaultWithIssuer(issuer);
		OAuth2TokenValidator<Jwt> claims = new AccountTokenValidator(clientId, clientManagementClientId);
		d.setJwtValidator(new DelegatingOAuth2TokenValidator<>(List.of(defaults, claims)));
		return d;
	}
}
