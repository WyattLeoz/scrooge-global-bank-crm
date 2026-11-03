package com.scrooge.crm.clientmanagement.infrastructure.eventbridge;

import com.scrooge.crm.clientmanagement.domain.audit.*;
import com.scrooge.crm.clientmanagement.infrastructure.config.BusinessEventProperties;
import com.scrooge.crm.clientmanagement.infrastructure.usermanagement.UserManagementImportAuditAdapter;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequestEntry;
import tools.jackson.databind.json.JsonMapper;

/** Selects direct audit publication while retaining legacy HTTP adapters for rollback. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "crm.client.audit-eventbridge-enabled", havingValue = "true")
public class CanonicalAuditPublisher {
    private final EventBridgeClient client;
    private final BusinessEventProperties properties;
    private final JsonMapper json = JsonMapper.builder().build();

    public CanonicalAuditPublisher(EventBridgeClient client, BusinessEventProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    @Bean
    @Primary
    AuditStorePort eventBridgeClientAudit() {
        return new AuditStorePort() {
            public void store(AuditEvent event) {
                String action = switch (event.action()) {
                    case CREATE -> "CLIENT_CREATED";
                    case READ -> "CLIENT_READ";
                    case UPDATE -> "CLIENT_UPDATED";
                    case DELETE -> "CLIENT_DELETED";
                    case VERIFY -> "CLIENT_VERIFIED";
                    case NOTE_ADDED -> "CLIENT_NOTE_ADDED";
                    case NOTE_UPDATED -> "CLIENT_NOTE_UPDATED";
                    case NOTE_DELETED -> "CLIENT_NOTE_DELETED";
                    case VERIFICATION_LINK_SENT -> "CLIENT_VERIFICATION_LINK_SENT";
                    case REMINDER_COMPLETED -> "CLIENT_REMINDER_COMPLETED";
                    case REMINDER_SNOOZED -> "CLIENT_REMINDER_SNOOZED";
                    case REMINDER_REOPENED -> "CLIENT_REMINDER_REOPENED";
                    case ERASE -> "CLIENT_ERASED";
                };
                publish(event.eventId(), event.deduplicationKey(), event.legalEntityId(),
                        event.correlationId(), event.actorId(), event.clientId(), null, null,
                        action, event.outcome() == AuditOutcome.SUCCESS ? "SUCCEEDED" : event.outcome().name(),
                        null, event.occurredAt());
            }

            public void store(AuthorizationAuditEvent event) {
                publish(event.eventId(), event.deduplicationKey(), event.legalEntityId(),
                        event.correlationId(), event.actorReference(), null, null, null,
                        "CLIENT_AUTHORIZATION_CHECKED", event.outcome().name(), event.reason(), event.occurredAt());
            }
        };
    }

    @Bean
    @Primary
    AuditDeliveryPort<AccountAuditOutbox> eventBridgeAccountAudit() {
        return (event, entity) -> publish(event.eventId(), event.operationId(), entity,
                event.correlationId(), event.actorId(), event.clientId(), event.accountId(), null,
                event.action(), event.outcome(), null, event.occurredAt());
    }

    @Bean
    @Primary
    AuditDeliveryPort<TransactionReadAuditOutbox> eventBridgeTransactionAudit() {
        return (event, entity) -> publish(event.eventId(), event.operationId(), entity,
                event.correlationId(), event.actorId(), event.clientId(), event.accountId(), event.transactionId(),
                event.action().name(), event.outcome().name(), event.reasonCategory(), event.occurredAt());
    }

    @Bean
    @Primary
    AuditDeliveryPort<ImportAuditOutbox> eventBridgeImportAudit() {
        return (event, entity) -> publish(event.eventId(), event.operationId(), entity,
                event.correlationId(), event.actorId(), null, null, null, event.action().name(),
                UserManagementImportAuditAdapter.canonicalOutcome(event.outcome()),
                UserManagementImportAuditAdapter.canonicalReason(event.outcome(), event.reasonCategory()),
                event.occurredAt());
    }

    void publish(UUID id, String key, String entity, String correlation, String actor,
            UUID clientId, UUID accountId, UUID transactionId, String action, String outcome,
            String reason, Instant occurredAt) {
        if (entity == null || entity.isBlank()) throw new IllegalArgumentException("legal entity is required");
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("schemaVersion", 1);
        detail.put("eventId", id.toString());
        detail.put("idempotencyKey", key);
        detail.put("legalEntityId", entity);
        detail.put("correlationId", correlation);
        detail.put("actorId", actor);
        if (clientId != null) detail.put("clientId", clientId.toString());
        if (accountId != null) detail.put("accountId", accountId.toString());
        if (transactionId != null) detail.put("transactionId", transactionId.toString());
        detail.put("action", action);
        detail.put("outcome", outcome);
        if (reason != null) detail.put("reasonCode", reason);
        detail.put("occurredAt", occurredAt.toString());
        try {
            var response = client.putEvents(PutEventsRequest.builder().entries(PutEventsRequestEntry.builder()
                    .eventBusName(properties.busName()).source("crm.client-management")
                    .detailType("CRM Audit Event").detail(json.writeValueAsString(detail)).build()).build());
            if (response.failedEntryCount() == null || response.failedEntryCount() != 0) {
                throw new AuditStoreException("EventBridge rejected audit event");
            }
        } catch (AuditStoreException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new AuditStoreException("EventBridge audit publication failed", failure);
        }
    }
}
