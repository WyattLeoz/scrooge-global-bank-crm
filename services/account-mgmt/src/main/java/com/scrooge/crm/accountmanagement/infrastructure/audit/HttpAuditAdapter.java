package com.scrooge.crm.accountmanagement.infrastructure.audit;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.scrooge.crm.accountmanagement.domain.AuditDeliveryOutcome;
import com.scrooge.crm.accountmanagement.domain.AuditDeliveryPort;
import com.scrooge.crm.accountmanagement.domain.AuditOutbox;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@Profile("!local")
public class HttpAuditAdapter implements AuditDeliveryPort {
	private static final String REGISTRATION_ID = "user-management-audit";
	private static final String PRINCIPAL = "account-management-audit-producer";
	private final RestClient client;
	private final String legalEntityId;

	public HttpAuditAdapter(@Qualifier("auditManagementRestClient") RestClient client,
			@Value("${crm.security.legal-entity-id}") String legalEntityId) {
		this.client = client;
		this.legalEntityId = legalEntityId;
	}

	@Override
	public AuditDeliveryOutcome deliver(AuditOutbox event) {
		return client.post().uri("/internal/v1/audit-events").attributes(clientRegistrationId(REGISTRATION_ID))
				.attributes(principal(PRINCIPAL))
				.body(new Payload(1, event.eventId(), event.operationId(), legalEntityId, event.correlationId(),
						event.actorId(), event.clientId(), event.accountId(), event.action(), event.outcome(),
						event.occurredAt()))
				.exchange((request, response) -> classify(response.getStatusCode().value()));
	}

	private static AuditDeliveryOutcome classify(int status) {
		if (status == 201)
			return AuditDeliveryOutcome.ACCEPTED;
		if (status == 200)
			return AuditDeliveryOutcome.ALREADY_PRESENT;
		if (status == 409)
			return AuditDeliveryOutcome.INTEGRITY_CONFLICT;
		if (status == 429 || status >= 500)
			return AuditDeliveryOutcome.RETRYABLE_FAILURE;
		return AuditDeliveryOutcome.PERMANENT_FAILURE;
	}

	record Payload(int schemaVersion, java.util.UUID eventId, String idempotencyKey, String legalEntityId,
			String correlationId, String actorId, java.util.UUID clientId, java.util.UUID accountId, String action,
			String outcome, java.time.Instant occurredAt) {
	}
}
