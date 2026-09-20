package com.scrooge.crm.accountmanagement.infrastructure.http;

import com.scrooge.crm.accountmanagement.domain.ClientAuthorizationPort;
import com.scrooge.crm.accountmanagement.infrastructure.config.IntegrationProperties;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@Profile("!local")
public class ClientServiceAdapter implements ClientAuthorizationPort {
	private final RestClient client;

	public ClientServiceAdapter(RestClient.Builder b, IntegrationProperties p) {
		client = b.baseUrl(p.clientBaseUrl().toString()).build();
	}

	public void authorize(UUID clientId, Actor actor, ClientAction action, String correlationId) {
		client.post().uri("/internal/v1/client-authorization-decisions")
				.header("Authorization", "Bearer " + actor.accessToken()).header("X-Correlation-ID", correlationId)
				.body(new Request(clientId, action.name(), actor.legalEntityId())).retrieve().toBodilessEntity();
	}

	record Request(UUID clientId, String action, String legalEntityId) {
	}
}
