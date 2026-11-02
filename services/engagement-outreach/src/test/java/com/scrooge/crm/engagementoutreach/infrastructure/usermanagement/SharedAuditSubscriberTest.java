package com.scrooge.crm.engagementoutreach.infrastructure.usermanagement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.event.DeliveryResult;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEvent;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Delivery to the shared audit store: status mapping, canonical actions, and an encrypted payload. */
class SharedAuditSubscriberTest {

    private static final String AUDIT = "/internal/v1/audit-events";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private StubServer stub;
    private SharedAuditSubscriber subscriber;
    private java.util.Map<UUID, String> envelopes;

    @BeforeEach
    void start() throws Exception {
        stub = new StubServer();
        envelopes = new java.util.concurrent.ConcurrentHashMap<>();
        subscriber = new SharedAuditSubscriber(new IntegrationClients(IntegrationFixtures.propertiesFor(stub)),
                (id, create) -> envelopes.computeIfAbsent(id, ignored -> create.get()));
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    private static DomainEvent event(String type, String payload) {
        return new DomainEvent(UUID.randomUUID(), type, 1, UUID.randomUUID(), "a1111111-1111-4111-8111-111111111111",
                "corr-1", Instant.parse("2026-10-13T02:00:00Z"), JSON.readTree(payload));
    }

    @ParameterizedTest(name = "HTTP {0} -> {1}")
    @CsvSource({"201, DELIVERED", "200, DELIVERED", "409, PERMANENT_FAILURE", "400, PERMANENT_FAILURE",
            "429, RETRY", "500, RETRY", "503, RETRY"})
    void statusesMapToDeliveryResults(int status, DeliveryResult expected) {
        stub.answer(AUDIT, status, "{}");

        assertThat(subscriber.deliver(event("ATTEMPT_LOGGED", "{\"outcome\":\"CONNECTED\"}"))).isEqualTo(expected);
    }

    @Test
    void lostResponseAndANewSubscriberReuseTheStoredEnvelope() {
        DomainEvent event = event("ATTEMPT_LOGGED", "{\"outcome\":\"CONNECTED\"}");
        stub.answer(AUDIT, 201, "{}", Duration.ofMillis(2500));
        assertThat(subscriber.deliver(event)).isEqualTo(DeliveryResult.RETRY);
        var restarted = new SharedAuditSubscriber(new IntegrationClients(IntegrationFixtures.propertiesFor(stub)),
                (id, create) -> envelopes.computeIfAbsent(id, ignored -> create.get()));
        stub.answer(AUDIT, 200, "{}");
        assertThat(restarted.deliver(event)).isEqualTo(DeliveryResult.DELIVERED);
        assertThat(stub.bodies(AUDIT)).containsExactly(envelopes.get(event.getEventId()), envelopes.get(event.getEventId()));
    }

    @Test
    void persistenceFailurePreventsNetworkDelivery() {
        var failing = new SharedAuditSubscriber(new IntegrationClients(IntegrationFixtures.propertiesFor(stub)),
                (id, create) -> { throw new IllegalStateException("storage unavailable"); });
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> failing.deliver(event("ATTEMPT_LOGGED", "{}")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(stub.hits(AUDIT)).isZero();
    }

    @Test
    void aTimeoutIsRetried() {
        stub.answer(AUDIT, 201, "{}", Duration.ofMillis(2500));

        assertThat(subscriber.deliver(event("ATTEMPT_LOGGED", "{}"))).isEqualTo(DeliveryResult.RETRY);
    }

    @Test
    void thePayloadTravelsEncryptedUnderTheEventIdAsIdempotencyKey() throws Exception {
        stub.answer(AUDIT, 201, "{}");
        DomainEvent event = event("CLIENT_OUTREACH_CLOSED", "{\"reason\":\"DO_NOT_CONTACT\",\"closedAt\":\"2026-11-02T03:00:00Z\"}");

        subscriber.deliver(event);

        JsonNode sent = JSON.readTree(stub.bodies(AUDIT).getFirst());
        assertThat(sent.get("schemaVersion").intValue()).isEqualTo(1);
        assertThat(sent.get("eventId").stringValue()).isEqualTo(event.getEventId().toString());
        assertThat(sent.get("idempotencyKey").stringValue()).isEqualTo(event.getEventId().toString());
        assertThat(sent.get("action").stringValue()).isEqualTo("CLIENT_OUTREACH_CLOSED");
        assertThat(sent.get("legalEntityId").stringValue()).isEqualTo("sg");
        String ciphertext = sent.get("encryptedPayload").get("ciphertext").stringValue();
        assertThat(sent.get("encryptedPayload").get("keyId").stringValue()).isEqualTo("test-key-1");
        assertThat(stub.bodies(AUDIT).getFirst()).doesNotContain("DO_NOT_CONTACT", "2026-11-02T03:00:00Z");
        assertThat(new String(subscriber.cipher().decrypt(ciphertext), StandardCharsets.UTF_8))
                .isEqualTo(event.getPayload().toString());
    }

    /** Today's events, then those earlier releases wrote, which still deliver while the outbox drains. */
    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource(delimiter = '|', value = {
            "ATTEMPT_LOGGED           | {}                          | OUTREACH_ATTEMPT_LOGGED",
            "CONTACT_RULE_OVERRIDDEN  | {}                          | CONTACT_RULE_OVERRIDDEN",
            "CLIENT_OUTREACH_CLOSED   | {}                          | CLIENT_OUTREACH_CLOSED",
            "ENGAGEMENT_STATE_CHANGED | {}                          | ENGAGEMENT_STATE_CHANGED",
            "CLIENT_OUTREACH_REOPENED | {}                          | CLIENT_OUTREACH_REOPENED",
            "WORKFLOW_CHANGED         | {}                          | OUTREACH_WORKFLOW_CHANGED",
            "WORKFLOW_RUN_CHANGED     | {}                          | OUTREACH_WORKFLOW_RUN_CHANGED",
            "CAMPAIGN_CHANGED         | {\"change\":\"CREATED\"}        | CAMPAIGN_CREATED",
            "CAMPAIGN_CHANGED         | {\"change\":\"UPDATED\"}        | CAMPAIGN_UPDATED",
            "CAMPAIGN_CHANGED         | {\"change\":\"STATUS_CHANGED\"} | CAMPAIGN_STATUS_CHANGED",
    })
    void eventsMapToSharedAuditActions(String type, String payload, String action) {
        assertThat(SharedAuditSubscriber.action(event(type, payload))).isEqualTo(action);
    }

    @Test
    void anEventTypeWithNoActionIsRefused() {
        assertThatThrownBy(() -> SharedAuditSubscriber.action(event("SOMETHING_NEW", "{}")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
