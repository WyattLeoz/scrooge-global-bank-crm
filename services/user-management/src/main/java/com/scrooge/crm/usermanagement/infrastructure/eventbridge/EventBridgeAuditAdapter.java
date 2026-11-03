package com.scrooge.crm.usermanagement.infrastructure.eventbridge;

import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditSourceService;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditStorePort;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditEventBusProperties;
import com.scrooge.crm.usermanagement.infrastructure.config.SharedAuditOwnerProperties;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequestEntry;
import tools.jackson.databind.json.JsonMapper;

/** Publishes metadata-only canonical events to the shared EventBridge bus. */
@Component
@Primary
@ConditionalOnProperty(name = "crm.audit-event-bus.name")
public class EventBridgeAuditAdapter implements AuditPort, CanonicalAuditStorePort {

    static final String DETAIL_TYPE = "CRM Audit Event";
    private static final Logger log = LoggerFactory.getLogger(EventBridgeAuditAdapter.class);
    private static final DateTimeFormatter OCCURRED_AT = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd'T'HH:mm:ss")
            .appendFraction(ChronoField.NANO_OF_SECOND, 9, 9, true)
            .appendLiteral('Z')
            .toFormatter()
            .withZone(ZoneOffset.UTC);

    private final EventBridgeClient eventBridge;
    private final AuditEventBusProperties properties;
    private final SharedAuditOwnerProperties owner;
    private final JsonMapper json = JsonMapper.builder().build();

    public EventBridgeAuditAdapter(EventBridgeClient eventBridge, AuditEventBusProperties properties,
            SharedAuditOwnerProperties owner) {
        this.eventBridge = eventBridge;
        this.properties = properties;
        this.owner = owner;
    }

    @Override
    public AuditDeliveryOutcome deliver(AuditEvent event) {
        return deliver(CanonicalAuditEvent.fromUser(event, owner.legalEntityId()));
    }

    @Override
    public AuditDeliveryOutcome deliver(CanonicalAuditEvent event) {
        try {
            String detail = detail(event);
            var entry = PutEventsRequestEntry.builder()
                    .eventBusName(properties.name())
                    .source(source(event.sourceService()))
                    .detailType(DETAIL_TYPE)
                    .detail(detail)
                    .build();
            var response = eventBridge.putEvents(PutEventsRequest.builder().entries(entry).build());
            if (response.failedEntryCount() == 0) {
                return AuditDeliveryOutcome.ACCEPTED;
            }
            log.warn("EventBridge rejected audit eventId={} action={}", event.eventId(), event.action());
            return AuditDeliveryOutcome.UNAVAILABLE;
        } catch (RuntimeException failure) {
            log.warn("EventBridge audit delivery failed eventId={} action={} type={}",
                    event.eventId(), event.action(), failure.getClass().getSimpleName());
            return AuditDeliveryOutcome.UNAVAILABLE;
        }
    }

    String detail(CanonicalAuditEvent event) {
        try {
            Map<String, Object> fields = new TreeMap<>();
            fields.put("schemaVersion", event.schemaVersion());
            fields.put("eventId", event.eventId().toString());
            fields.put("idempotencyKey", event.idempotencyKey());
            fields.put("sourceService", normalizedSourceService(event.sourceService()));
            fields.put("legalEntityId", event.legalEntityId());
            fields.put("correlationId", event.correlationId());
            fields.put("actorId", event.actorId());
            fields.put("userId", string(event.userId()));
            fields.put("clientId", string(event.clientId()));
            fields.put("accountId", string(event.accountId()));
            fields.put("transactionId", string(event.transactionId()));
            fields.put("caseId", null);
            fields.put("action", event.action());
            fields.put("outcome", event.outcome().name());
            fields.put("reasonCode", event.reasonCode());
            fields.put("occurredAt", OCCURRED_AT.format(event.occurredAt()));

            String canonical = json.writeValueAsString(fields);
            Map<String, Object> detail = new TreeMap<>(fields);
            detail.remove("sourceService");
            detail.put("contentDigest", sha256(canonical));
            return json.writeValueAsString(detail);
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IllegalStateException("could not serialize canonical audit event", failure);
        }
    }

    private static String source(AuditSourceService source) {
        return switch (source) {
            case USER_MANAGEMENT -> "crm.user-management";
            case CLIENT_MANAGEMENT, ACCOUNT_MANAGEMENT -> "crm.client-management";
            case CLIENT_REQUEST_CASE_MANAGEMENT -> "crm.client-request-case-management";
            case ENGAGEMENT_OUTREACH -> "crm.engagement-outreach";
            case LAKE_EXPORTER -> "crm.lake-exporter";
        };
    }

    private static String normalizedSourceService(AuditSourceService source) {
        return source == AuditSourceService.ACCOUNT_MANAGEMENT
                ? AuditSourceService.CLIENT_MANAGEMENT.name()
                : source.name();
    }

    private static String string(Object value) {
        return value == null ? null : value.toString();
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
