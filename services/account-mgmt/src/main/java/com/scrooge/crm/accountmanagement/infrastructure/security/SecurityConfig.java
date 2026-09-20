package com.scrooge.crm.accountmanagement.infrastructure.security;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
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
	SecurityFilterChain chain(HttpSecurity http) throws Exception {
		return http.csrf(c -> c.disable())
				.authorizeHttpRequests(a -> a.requestMatchers("/actuator/health/**", "/accounts.html", "/account-ui/**")
						.permitAll().anyRequest().authenticated())
				.oauth2ResourceServer(o -> o.jwt(j -> {
				})).build();
	}

	@Bean
	JwtDecoder decoder(@Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
			@Value("${crm.security.client-id}") String clientId) {
		var d = (NimbusJwtDecoder) JwtDecoders.fromIssuerLocation(issuer);
		OAuth2TokenValidator<Jwt> defaults = JwtValidators.createDefaultWithIssuer(issuer);
		OAuth2TokenValidator<Jwt> claims = jwt -> {
			boolean ok = "access".equals(jwt.getClaimAsString("token_use"))
					&& clientId.equals(jwt.getClaimAsString("client_id")) && jwt.getSubject() != null
					&& jwt.getClaimAsString("custom:legal_entity_id") != null
					&& jwt.getClaimAsString("origin_jti") != null && jwt.getClaimAsInstant("auth_time") != null;
			return ok
					? OAuth2TokenValidatorResult.success()
					: OAuth2TokenValidatorResult.failure(
							new OAuth2Error("invalid_token", "Required access-token claims are invalid", null));
		};
		d.setJwtValidator(new DelegatingOAuth2TokenValidator<>(List.of(defaults, claims)));
		return d;
	}
}
