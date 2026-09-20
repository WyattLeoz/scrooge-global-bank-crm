package com.scrooge.crm.accountmanagement.infrastructure.config;

import com.scrooge.crm.accountmanagement.domain.*;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@Profile("local")
@EnableMethodSecurity
public class LocalDevelopmentConfig {
	public static final UUID DEMO_CLIENT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

	@Bean
	SecurityFilterChain localChain(HttpSecurity http) throws Exception {
		return http.csrf(c -> c.disable())
				.authorizeHttpRequests(a -> a.requestMatchers("/actuator/health/**", "/accounts.html", "/account-ui/**")
						.permitAll().anyRequest().authenticated())
				.oauth2ResourceServer(o -> o.jwt(j -> {
				})).build();
	}

	@Bean
	JwtDecoder localDecoder() {
		return token -> Jwt.withTokenValue(token).header("alg", "local-only").subject("local-agent")
				.issuedAt(Instant.now().minusSeconds(60)).expiresAt(Instant.now().plusSeconds(3600))
				.claim("scope", "accounts.read accounts.write").claim("token_use", "access")
				.claim("client_id", "local-client").claim("custom:legal_entity_id", "sg-local").build();
	}

	@Bean
	ClientAuthorizationPort localClients() {
		return (clientId, actor, action, correlation) -> {
			if (!DEMO_CLIENT_ID.equals(clientId))
				throw new AccountException("client-not-found", "Client is unavailable");
		};
	}

	@Bean
	TransactionReferencePort localTransactions() {
		return (accountId, token, correlation) -> false;
	}

	@Bean
	AuditDeliveryPort localAudit() {
		return event -> {
		};
	}
}
