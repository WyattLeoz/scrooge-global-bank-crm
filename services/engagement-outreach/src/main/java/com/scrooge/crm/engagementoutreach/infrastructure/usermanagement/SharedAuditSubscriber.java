package com.scrooge.crm.engagementoutreach.infrastructure.usermanagement;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.scrooge.crm.engagementoutreach.domain.event.DeliveryResult;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEvent;
import com.scrooge.crm.engagementoutreach.domain.event.EventSubscriberPort;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.DependencyFailure;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResiliencePolicy;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResilientCall;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Delivers domain events to the shared audit store in User Management (spec §12):
 * {@code POST /internal/v1/audit-events} with the canonical ingest request client-management uses,
 * the payload encrypted with AES-GCM. {@code eventId} is the idempotency key, so redelivery is safe.
 *
 * <p>200/201 delivered; 409 (the store holds different content for this id) and other 4xx are
 * permanent; 429, 5xx, timeouts, token failures and an open breaker are retried by the outbox.
 */
public final class SharedAuditSubscriber implements EventSubscriberPort {

    public static final String NAME = "SHARED_AUDIT";
    private static final int SCHEMA_VERSION = 1;

    private final RestClient client;
    private final ResilientCall guard;
    private final AuditPayloadCipher cipher;
    private final String legalEntityId;
    private final AuditEnvelopeStore envelopes;
    private final JsonMapper json = JsonMapper.builder().build();

    public SharedAuditSubscriber(IntegrationClients clients, AuditEnvelopeStore envelopes) {
        this(clients, ResiliencePolicy.sharedAudit(), envelopes);
    }

    SharedAuditSubscriber(IntegrationClients clients, ResiliencePolicy policy, AuditEnvelopeStore envelopes) {
        this.envelopes = envelopes;
        this.client = clients.userManagement(policy);
        this.guard = new ResilientCall(policy);
        this.cipher = new AuditPayloadCipher(clients.properties().auditKeyId(), clients.properties().auditKey());
        this.legalEntityId = clients.properties().legalEntityId();
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean accepts(EventType type) {
        return true;
    }

    @Override
    public DeliveryResult deliver(DomainEvent event) {
        try {
            String envelope = envelopes.getOrCreate(event.getEventId(), () -> json.writeValueAsString(request(event)));
            int status = guard.call(() -> post(envelope));
            if (status == 200 || status == 201) {
                return DeliveryResult.DELIVERED;
            }
            return DeliveryResult.PERMANENT_FAILURE;
        } catch (DependencyFailure e) {
            return DeliveryResult.RETRY;
        }
    }

    IngestRequest request(DomainEvent event) {
        return new IngestRequest(SCHEMA_VERSION, event.getEventId(), event.getEventId().toString(), legalEntityId,
                event.getCorrelationId(), event.getActorId(), event.getClientId(), action(event), "SUCCEEDED",
                null, event.getOccurredAt(), new EncryptedPayload(cipher.keyId(),
                        cipher.encrypt(event.getPayload().toString().getBytes(StandardCharsets.UTF_8))));
    }

    AuditPayloadCipher cipher() {
        return cipher;
    }

    /** The §12 audit action names. Campaign changes split by what changed. */
    static String action(DomainEvent event) {
        return switch (EventType.valueOf(event.getEventType())) {
            case WORKFLOW_CHANGED -> "OUTREACH_WORKFLOW_CHANGED";
            case WORKFLOW_RUN_CHANGED -> "OUTREACH_WORKFLOW_RUN_CHANGED";
            case ATTEMPT_LOGGED -> "OUTREACH_ATTEMPT_LOGGED";
            case CONTACT_RULE_OVERRIDDEN -> "CONTACT_RULE_OVERRIDDEN";
            case ENGAGEMENT_STATE_CHANGED -> "ENGAGEMENT_STATE_CHANGED";
            case CLIENT_OUTREACH_CLOSED -> "CLIENT_OUTREACH_CLOSED";
            case CLIENT_OUTREACH_REOPENED -> "CLIENT_OUTREACH_REOPENED";
            case CAMPAIGN_CHANGED -> switch (event.getPayload().path("change").asString("")) {
                case "CREATED" -> "CAMPAIGN_CREATED";
                case "STATUS_CHANGED" -> "CAMPAIGN_STATUS_CHANGED";
                default -> "CAMPAIGN_UPDATED";
            };
        };
    }

    /** Throws {@link DependencyFailure} for the statuses worth retrying, so the breaker counts them. */
    private int post(String request) {
        int status;
        try {
            status = client.post()
                    .uri("/internal/v1/audit-events")
                    .attributes(clientRegistrationId(IntegrationClients.AUDIT))
                    .attributes(principal(IntegrationClients.MACHINE_PRINCIPAL))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .exchange((httpRequest, response) -> response.getStatusCode().value());
        } catch (RestClientException | OAuth2AuthorizationException e) {
            throw new DependencyFailure("audit-events failed", e);
        }
        if (status == 429 || status >= 500) {
            throw new DependencyFailure("audit-events answered " + status);
        }
        return status;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record IngestRequest(int schemaVersion, UUID eventId, String idempotencyKey, String legalEntityId,
            String correlationId, String actorId, UUID clientId, String action, String outcome, String reasonCode,
            Instant occurredAt, EncryptedPayload encryptedPayload) {
    }

    record EncryptedPayload(String keyId, String ciphertext) {
    }
}
