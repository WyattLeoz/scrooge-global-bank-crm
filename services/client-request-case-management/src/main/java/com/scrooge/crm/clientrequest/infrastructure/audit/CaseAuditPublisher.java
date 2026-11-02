package com.scrooge.crm.clientrequest.infrastructure.audit;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequestEntry;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "crm.client-request.audit.enabled", havingValue = "true")
public class CaseAuditPublisher {

    static final String SOURCE = "crm.client-request-case-management";
    static final String DETAIL_TYPE = "CRM Audit Event";
    private static final String SOURCE_SERVICE = "CLIENT_REQUEST_CASE_MANAGEMENT";
    private static final DateTimeFormatter OCCURRED_AT = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd'T'HH:mm:ss")
            .appendFraction(ChronoField.NANO_OF_SECOND, 9, 9, true)
            .appendLiteral('Z')
            .toFormatter()
            .withZone(ZoneOffset.UTC);

    private final EventBridgeClient eventBridge;
    private final AuditPublishingProperties properties;
    private final JsonMapper json = JsonMapper.builder().build();

    public CaseAuditPublisher(EventBridgeClient eventBridge, AuditPublishingProperties properties) {
        this.eventBridge = eventBridge;
        this.properties = properties;
    }

    public boolean publish(AuditOutbox event) {
        var entry = PutEventsRequestEntry.builder()
                .eventBusName(properties.eventBusName())
                .source(SOURCE)
                .detailType(DETAIL_TYPE)
                .detail(detail(event))
                .build();
        return eventBridge.putEvents(PutEventsRequest.builder().entries(entry).build()).failedEntryCount() == 0;
    }

    String detail(AuditOutbox event) {
        try {
            Map<String, Object> canonical = new TreeMap<>();
            canonical.put("schemaVersion", 1);
            canonical.put("eventId", event.eventId().toString());
            canonical.put("idempotencyKey", event.idempotencyKey());
            canonical.put("sourceService", SOURCE_SERVICE);
            canonical.put("legalEntityId", properties.legalEntityId());
            canonical.put("correlationId", "case-event:" + event.eventId());
            canonical.put("actorId", event.actorId());
            canonical.put("userId", null);
            canonical.put("clientId", uuidOrNull(event.clientId()));
            canonical.put("accountId", null);
            canonical.put("transactionId", null);
            canonical.put("caseId", event.caseId() == null ? null : event.caseId().toString());
            canonical.put("action", event.action());
            canonical.put("outcome", "SUCCEEDED");
            canonical.put("reasonCode", event.reasonCode());
            canonical.put("occurredAt", OCCURRED_AT.format(event.occurredAt()));
            // Only when there is one, so every other event's detail and digest stay exactly as before.
            if (event.origin() != null) {
                canonical.put("origin", event.origin());
            }

            String canonicalJson = json.writeValueAsString(canonical);
            Map<String, Object> detail = new TreeMap<>(canonical);
            detail.remove("sourceService");
            detail.put("contentDigest", sha256(canonicalJson));
            return json.writeValueAsString(detail);
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IllegalStateException("could not serialize case audit event", failure);
        }
    }

    private static String uuidOrNull(String value) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value).toString();
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
