package com.scrooge.crm.accountmanagement.infrastructure.http;

import com.scrooge.crm.accountmanagement.domain.TransactionReferencePort;
import com.scrooge.crm.accountmanagement.infrastructure.config.IntegrationProperties;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@Profile("!local & !local-test")
public class TransactionServiceAdapter implements TransactionReferencePort {
	private final RestClient client;

	public TransactionServiceAdapter(RestClient.Builder b, IntegrationProperties p) {
		client = b.baseUrl(p.transactionBaseUrl().toString()).build();
	}

	public boolean hasReferences(UUID id, String token, String correlation) {
		var r = client.get().uri("/internal/v1/accounts/{id}/transaction-reference", id)
				.header("Authorization", "Bearer " + token).header("X-Correlation-ID", correlation).retrieve()
				.body(Response.class);
		return r != null && r.hasReferences();
	}

	record Response(boolean hasReferences) {
	}
}
