package com.scrooge.crm.accountmanagement.infrastructure.audit;
import com.scrooge.crm.accountmanagement.domain.*;
import com.scrooge.crm.accountmanagement.infrastructure.config.IntegrationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
@Component
@Profile("!local")
public class HttpAuditAdapter implements AuditDeliveryPort {
	private final RestClient client;
	public HttpAuditAdapter(RestClient.Builder b, IntegrationProperties p) {
		client = b.baseUrl(p.auditBaseUrl().toString()).build();
	}
	public void deliver(AuditOutbox e) {
		client.post().uri("/internal/v1/audit-events").header("Idempotency-Key", e.eventId().toString())
				.body(new Payload(e.eventId(), e.operationId(), e.correlationId(), e.actorSubject(), e.clientId(),
						e.accountId(), e.action(), e.outcome(), e.occurredAt()))
				.retrieve().toBodilessEntity();
	}
	record Payload(java.util.UUID eventId, String operationId, String correlationId, String actorSubject,
			java.util.UUID clientId, java.util.UUID accountId, String action, String outcome,
			java.time.Instant occurredAt) {
	}
}
