package com.scrooge.crm.engagementoutreach.infrastructure.erasure;

import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasure;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The erasure queue's message contract: the EventBridge event exactly as the rule delivers it,
 * {@code {"source":"crm.client-management","detail-type":"client.erased","detail":{"eventId":…,
 * "data":{"clientId":…,"legalEntityId":…,"erasedAt":…}}}}. Anything else is unreadable.
 */
final class ClientErasedMessage {

    static final String SOURCE = "crm.client-management";
    static final String DETAIL_TYPE = "client.erased";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ClientErasedMessage() {
    }

    static Optional<ClientErasure> parse(String body) {
        try {
            JsonNode event = JSON.readTree(body);
            if (!event.isObject() || !SOURCE.equals(text(event, "source"))
                    || !DETAIL_TYPE.equals(text(event, "detail-type"))) {
                return Optional.empty();
            }
            JsonNode detail = event.path("detail");
            JsonNode data = detail.path("data");
            String eventId = text(detail, "eventId");
            String clientId = text(data, "clientId");
            String legalEntityId = text(data, "legalEntityId");
            String erasedAt = text(data, "erasedAt");
            if (eventId == null || clientId == null || legalEntityId == null || erasedAt == null) {
                return Optional.empty();
            }
            return Optional.of(new ClientErasure(UUID.fromString(eventId), UUID.fromString(clientId),
                    legalEntityId, Instant.parse(erasedAt)));
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}
