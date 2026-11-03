package com.scrooge.crm.engagementoutreach.infrastructure.erasure;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasure;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The erasure queue's message: the EventBridge event as the rule delivers it. */
class ClientErasedMessageTest {

    static final String EVENT_ID = "0b0e7a64-3f1e-4c55-9d2a-6a1c2e7f0001";
    static final String CLIENT_ID = "6f1c1f9e-0d7f-4c55-8a51-0f2b8f1f3c11";

    static String body(String legalEntityId) {
        return """
                {"version":"0","id":"7bf73129-1428-4cd3-a780-95db273d1602","detail-type":"client.erased",
                 "source":"crm.client-management","account":"123456789012","time":"2026-11-03T02:00:00Z",
                 "region":"ap-southeast-1","resources":[],
                 "detail":{"eventId":"%s","deduplicationKey":"client-erased:%s",
                           "data":{"clientId":"%s","legalEntityId":"%s","erasedAt":"2026-11-03T01:59:58.123Z"}}}
                """.formatted(EVENT_ID, CLIENT_ID, CLIENT_ID, legalEntityId);
    }

    @Test
    void readsTheEventBridgeEvent() {
        ClientErasure erasure = ClientErasedMessage.parse(body("sg")).orElseThrow();

        assertThat(erasure.eventId()).isEqualTo(UUID.fromString(EVENT_ID));
        assertThat(erasure.clientId()).isEqualTo(UUID.fromString(CLIENT_ID));
        assertThat(erasure.legalEntityId()).isEqualTo("sg");
        assertThat(erasure.erasedAt()).isEqualTo(Instant.parse("2026-11-03T01:59:58.123Z"));
    }

    @Test
    void anotherLegalEntityIsStillReadable() {
        // Whether this deployment serves it is the erasure service's decision, not the parser's.
        assertThat(ClientErasedMessage.parse(body("my")).orElseThrow().legalEntityId()).isEqualTo("my");
    }

    @Test
    void refusesOtherSourcesAndDetailTypes() {
        assertThat(ClientErasedMessage.parse(body("sg").replace("crm.client-management", "crm.user-management")))
                .isEmpty();
        assertThat(ClientErasedMessage.parse(body("sg").replace("\"client.erased\"", "\"client.updated\"")))
                .isEmpty();
        assertThat(ClientErasedMessage.parse(body("sg").replace("\"source\":\"crm.client-management\",", "")))
                .isEmpty();
    }

    @Test
    void refusesMalformedMessages() {
        assertThat(ClientErasedMessage.parse("not json")).isEmpty();
        assertThat(ClientErasedMessage.parse("")).isEmpty();
        assertThat(ClientErasedMessage.parse(null)).isEmpty();
        assertThat(ClientErasedMessage.parse("[]")).isEmpty();
        // The detail on its own, without the EventBridge envelope.
        assertThat(ClientErasedMessage.parse("{\"eventId\":\"" + EVENT_ID + "\",\"data\":{\"clientId\":\""
                + CLIENT_ID + "\"}}")).isEmpty();
        assertThat(ClientErasedMessage.parse(body("sg").replace("\"clientId\":\"" + CLIENT_ID + "\"",
                "\"clientId\":\"not-a-uuid\""))).isEmpty();
        assertThat(ClientErasedMessage.parse(body("sg").replace("\"clientId\":\"" + CLIENT_ID + "\",", "")))
                .isEmpty();
        assertThat(ClientErasedMessage.parse(body("sg").replace("\"eventId\":\"" + EVENT_ID + "\",", "")))
                .isEmpty();
        assertThat(ClientErasedMessage.parse(body(""))).isEmpty();
        assertThat(ClientErasedMessage.parse(body("sg").replace("2026-11-03T01:59:58.123Z", "yesterday")))
                .isEmpty();
        assertThat(ClientErasedMessage.parse(body("sg").replace("\"clientId\":\"" + CLIENT_ID + "\"",
                "\"clientId\":42"))).isEmpty();
    }
}
