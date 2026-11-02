package com.scrooge.crm.clientrequest.infrastructure.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class CaseAuditPublisherTest {

    private static final Instant AT = Instant.parse("2026-11-03T02:00:00.123Z");
    private final CaseAuditPublisher publisher = new CaseAuditPublisher(mock(EventBridgeClient.class),
        new AuditPublishingProperties(true, "bus", "ap-southeast-1", "sg", Duration.ofSeconds(5)));
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void anActionWithAnOriginAndAReasonCarriesBothAndADigestTheLambdaRecomputes() throws Exception {
        UUID caseId = UUID.fromString("39417f9f-e800-416c-bdfc-c39b4c84aedc");
        AuditOutbox event = AuditOutbox.action("CASE_REPLY_DRAFTED", caseId, "4cb8d49c-6e09-4c51-9b40-b91991554dc1", "agent-1", AT,
            "STANDARD_REPLY", "MODEL_OFF");

        JsonNode detail = json.readTree(publisher.detail(event));

        assertThat(detail.get("origin").asString()).isEqualTo("STANDARD_REPLY");
        assertThat(detail.get("reasonCode").asString()).isEqualTo("MODEL_OFF");
        // The Lambda's canonical form: sorted keys, no spaces, sourceService instead of the digest.
        String canonical = "{\"accountId\":null,\"action\":\"CASE_REPLY_DRAFTED\",\"actorId\":\"agent-1\",\"caseId\":\"" + caseId
            + "\",\"clientId\":\"4cb8d49c-6e09-4c51-9b40-b91991554dc1\",\"correlationId\":\"case-event:" + event.eventId()
            + "\",\"eventId\":\"" + event.eventId() + "\",\"idempotencyKey\":\"" + event.idempotencyKey()
            + "\",\"legalEntityId\":\"sg\",\"occurredAt\":\"2026-11-03T02:00:00.123000000Z\",\"origin\":\"STANDARD_REPLY\","
            + "\"outcome\":\"SUCCEEDED\",\"reasonCode\":\"MODEL_OFF\",\"schemaVersion\":1,"
            + "\"sourceService\":\"CLIENT_REQUEST_CASE_MANAGEMENT\",\"transactionId\":null,\"userId\":null}";
        assertThat(detail.get("contentDigest").asString()).isEqualTo(sha256(canonical));
    }

    @Test
    void anEventWithoutAnOriginHasNoOriginField() throws Exception {
        AuditOutbox event = AuditOutbox.action("CASE_ATTACHMENT_DOWNLOADED", UUID.randomUUID(), null, "agent-1", AT, null, null);

        JsonNode detail = json.readTree(publisher.detail(event));

        assertThat(detail.has("origin")).isFalse();
        assertThat(detail.get("reasonCode").isNull()).isTrue();
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
