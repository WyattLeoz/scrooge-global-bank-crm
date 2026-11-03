package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAccessPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStorePort;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Delivers Client audit events to, and reads Client activity from, the User
 * Management-owned shared audit store. Ciphertext is forwarded byte-for-byte and
 * never decrypted here.
 */
@Component
public class UserManagementAuditAdapter implements AuditStorePort, AuditAccessPort {

    static final String CLIENT_REGISTRATION_ID = "user-management-audit";
    static final String MACHINE_PRINCIPAL = "client-management-audit";
    static final String SOURCE_SERVICE = "CLIENT_MANAGEMENT";
    static final String AUTHORIZATION_ACTION = "CLIENT_AUTHORIZATION_CHECKED";
    private static final int SCHEMA_VERSION = 1;
    private static final Map<AuditAction, String> CANONICAL_ACTIONS = Map.ofEntries(
        Map.entry(AuditAction.CREATE, "CLIENT_CREATED"),
        Map.entry(AuditAction.READ, "CLIENT_READ"),
        Map.entry(AuditAction.UPDATE, "CLIENT_UPDATED"),
        Map.entry(AuditAction.DELETE, "CLIENT_DELETED"),
        Map.entry(AuditAction.VERIFY, "CLIENT_VERIFIED"),
        Map.entry(AuditAction.NOTE_ADDED, "CLIENT_NOTE_ADDED"),
        Map.entry(AuditAction.NOTE_UPDATED, "CLIENT_NOTE_UPDATED"),
        Map.entry(AuditAction.NOTE_DELETED, "CLIENT_NOTE_DELETED"),
        Map.entry(AuditAction.VERIFICATION_LINK_SENT, "CLIENT_VERIFICATION_LINK_SENT"),
        Map.entry(AuditAction.REMINDER_COMPLETED, "CLIENT_REMINDER_COMPLETED"),
        Map.entry(AuditAction.REMINDER_SNOOZED, "CLIENT_REMINDER_SNOOZED"),
        Map.entry(AuditAction.REMINDER_REOPENED, "CLIENT_REMINDER_REOPENED"),
        Map.entry(AuditAction.ERASE, "CLIENT_ERASED")
    );
    private static final Map<String, AuditAction> SUPPORTED_ACTIVITY_ACTIONS = Map.ofEntries(
        Map.entry("CLIENT_CREATED", AuditAction.CREATE),
        Map.entry("CLIENT_READ", AuditAction.READ),
        Map.entry("CLIENT_UPDATED", AuditAction.UPDATE),
        Map.entry("CLIENT_DELETED", AuditAction.DELETE),
        Map.entry("CLIENT_VERIFIED", AuditAction.VERIFY),
        Map.entry("CLIENT_NOTE_ADDED", AuditAction.NOTE_ADDED),
        Map.entry("CLIENT_NOTE_UPDATED", AuditAction.NOTE_UPDATED),
        Map.entry("CLIENT_NOTE_DELETED", AuditAction.NOTE_DELETED),
        Map.entry("CLIENT_VERIFICATION_LINK_SENT", AuditAction.VERIFICATION_LINK_SENT),
        Map.entry("CLIENT_REMINDER_COMPLETED", AuditAction.REMINDER_COMPLETED),
        Map.entry("CLIENT_REMINDER_SNOOZED", AuditAction.REMINDER_SNOOZED),
        Map.entry("CLIENT_REMINDER_REOPENED", AuditAction.REMINDER_REOPENED),
        Map.entry("CLIENT_ERASED", AuditAction.ERASE),
        Map.entry("ACCOUNT_CREATED", AuditAction.CREATE),
        Map.entry("ACCOUNT_READ", AuditAction.READ),
        Map.entry("ACCOUNTS_LISTED", AuditAction.READ),
        Map.entry("ACCOUNT_DELETED", AuditAction.DELETE),
        Map.entry("TRANSACTIONS_LISTED", AuditAction.READ),
        Map.entry("TRANSACTION_READ", AuditAction.READ)
    );

    private final RestClient restClient;

    public UserManagementAuditAdapter(@Qualifier("userManagementRestClient") RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public void store(AuditEvent event) {
        deliver(new IngestRequest(
            SCHEMA_VERSION,
            event.eventId(),
            event.deduplicationKey(),
            event.legalEntityId(),
            event.correlationId(),
            event.actorId(),
            event.clientId(),
            CANONICAL_ACTIONS.get(event.action()),
            canonicalOutcome(event.outcome()),
            null,
            event.occurredAt(),
            new EncryptedPayload(
                event.changeData().keyId(),
                Base64.getEncoder().encodeToString(event.changeData().ciphertext())
            )
        ));
    }

    @Override
    public void store(AuthorizationAuditEvent event) {
        deliver(new IngestRequest(
            SCHEMA_VERSION,
            event.eventId(),
            event.deduplicationKey(),
            event.legalEntityId(),
            event.correlationId(),
            event.actorReference(),
            null,
            AUTHORIZATION_ACTION,
            event.outcome().name(),
            event.reason(),
            event.occurredAt(),
            null
        ));
    }

    @Override
    public Page<ClientActivitySummary> findClientActivity(String legalEntityId, UUID clientId, Pageable pageable) {
        ActivityPage response;
        try {
            response = restClient.get()
                .uri(uri -> uri.path("/internal/v1/clients/{clientId}/audit-events")
                    .queryParam("page", pageable.getPageNumber())
                    .queryParam("size", pageable.getPageSize())
                    .build(clientId))
                .attributes(clientRegistrationId(CLIENT_REGISTRATION_ID))
                .attributes(principal(MACHINE_PRINCIPAL))
                .retrieve()
                .body(ActivityPage.class);
        } catch (RestClientException | OAuth2AuthorizationException exception) {
            throw new AuditStoreException("Shared audit activity read failed", exception);
        }
        if (response == null || response.items() == null) {
            throw new AuditStoreException("Shared audit activity response is empty");
        }
        List<ClientActivitySummary> items = response.items().stream()
            .map(item -> toSummary(item, legalEntityId, clientId))
            .toList();
        return new PageImpl<>(items, pageable, response.totalItems());
    }

    private void deliver(IngestRequest request) {
        postCanonicalEvent(restClient, CLIENT_REGISTRATION_ID, MACHINE_PRINCIPAL, request);
    }

    /**
     * Shared canonical audit POST and status classification, reused by every audit producer so
     * delivery, integrity-conflict, retry, and permanent-rejection handling stay identical across
     * sources.
     */
    static void postCanonicalEvent(RestClient restClient, String registrationId, String principalName, Object body) {
        HttpStatusCode status;
        try {
            status = restClient.post()
                .uri("/internal/v1/audit-events")
                .attributes(clientRegistrationId(registrationId))
                .attributes(principal(principalName))
                .body(body)
                .exchange((httpRequest, httpResponse) -> httpResponse.getStatusCode());
        } catch (RestClientException | OAuth2AuthorizationException exception) {
            throw new AuditStoreException("Shared audit delivery failed", exception);
        }
        classify(status.value());
    }

    static void classify(int status) {
        if (status == 200 || status == 201) {
            return;
        }
        if (status == 409) {
            throw new PermanentAuditDeliveryException("INTEGRITY_CONFLICT",
                "Shared audit owner holds different content for this event ID");
        }
        if (status == 429 || status >= 500) {
            throw new AuditStoreException("Shared audit owner is temporarily unavailable (HTTP " + status + ")");
        }
        throw new PermanentAuditDeliveryException("PERMANENT_REJECTION",
            "Shared audit owner rejected the event (HTTP " + status + ")");
    }

    private static String canonicalOutcome(AuditOutcome outcome) {
        return outcome == AuditOutcome.SUCCESS ? "SUCCEEDED" : outcome.name();
    }

    private static ClientActivitySummary toSummary(ActivityItem item, String legalEntityId, UUID clientId) {
        if (item == null || !SOURCE_SERVICE.equals(item.sourceService())
            || !legalEntityId.equals(item.legalEntityId()) || !clientId.equals(item.clientId())) {
            throw new AuditStoreException("Shared audit returned an event outside the requested client scope");
        }
        AuditAction action = SUPPORTED_ACTIVITY_ACTIONS.get(item.action());
        AuditOutcome outcome = switch (item.outcome() == null ? "" : item.outcome()) {
            case "SUCCEEDED" -> AuditOutcome.SUCCESS;
            case "DENIED" -> AuditOutcome.DENIED;
            case "FAILED" -> AuditOutcome.FAILED;
            default -> null;
        };
        if (action == null || outcome == null) {
            throw new AuditStoreException("Shared audit returned an unsupported Client activity event");
        }
        try {
            return new ClientActivitySummary(item.eventId(), item.clientId(), item.actorId(), action, outcome,
                item.occurredAt(), item.correlationId());
        } catch (IllegalArgumentException invalid) {
            throw new AuditStoreException("Shared audit returned an incomplete Client activity event", invalid);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record IngestRequest(
        int schemaVersion,
        UUID eventId,
        String idempotencyKey,
        String legalEntityId,
        String correlationId,
        String actorId,
        UUID clientId,
        String action,
        String outcome,
        String reasonCode,
        Instant occurredAt,
        EncryptedPayload encryptedPayload
    ) {
    }

    record EncryptedPayload(String keyId, String ciphertext) {
    }

    record ActivityPage(List<ActivityItem> items, int page, int size, long totalItems) {
    }

    record ActivityItem(
        UUID eventId,
        String sourceService,
        String legalEntityId,
        String actorId,
        UUID clientId,
        String action,
        String outcome,
        Instant occurredAt,
        String correlationId
    ) {
    }
}
