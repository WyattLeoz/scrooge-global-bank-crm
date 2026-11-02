package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class UserManagementAuditAdapterTest {

    private static final String FIXTURE = "src/test/resources/contracts/audit/client-updated.json";
    private static final UUID EVENT_ID = UUID.fromString("55555555-5555-4555-8555-555555555555");
    private static final UUID CLIENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final String ACTOR_ID = "44444444-4444-4444-8444-444444444444";
    private static final Instant OCCURRED_AT = Instant.parse("2026-09-21T00:00:00Z");
    private static final String INGEST_URL = "https://users.test/internal/v1/audit-events";

    @Test
    void sendsTheExactCanonicalClientEnvelopeWithUnchangedCiphertext() throws IOException {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().json(Files.readString(Path.of(FIXTURE)), JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED));

        fixture.adapter.store(businessEvent());

        fixture.server.verify();
        assertThat(fixture.registrationIds).containsExactly("user-management-audit");
    }

    @Test
    void sendsAuthorizationEvidenceWithABoundedReasonCodeAndNoPayload() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL))
            .andExpect(content().json("""
                {
                  "schemaVersion": 1,
                  "eventId": "55555555-5555-4555-8555-555555555555",
                  "idempotencyKey": "authorization:55555555-5555-4555-8555-555555555555",
                  "legalEntityId": "SG",
                  "correlationId": "correlation-3",
                  "actorId": "cognito-subject",
                  "action": "CLIENT_AUTHORIZATION_CHECKED",
                  "outcome": "DENIED",
                  "reasonCode": "USER_INACTIVE",
                  "occurredAt": "2026-09-21T00:00:00Z"
                }
                """, JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED));

        fixture.adapter.store(new AuthorizationAuditEvent(EVENT_ID, "authorization:" + EVENT_ID, "correlation-3",
            "SG", "cognito-subject", AuthorizationAuditOutcome.DENIED, "USER_INACTIVE", OCCURRED_AT));

        fixture.server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 201})
    void acceptsNewAndIdenticalReplayResponses(int status) {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL)).andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatNoException().isThrownBy(() -> fixture.adapter.store(businessEvent()));
    }

    @Test
    void classifiesAContentConflictAsAPermanentIntegrityFailure() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL)).andRespond(withStatus(HttpStatus.CONFLICT));

        assertThatThrownBy(() -> fixture.adapter.store(businessEvent()))
            .isInstanceOfSatisfying(PermanentAuditDeliveryException.class,
                failure -> assertThat(failure.category()).isEqualTo("INTEGRITY_CONFLICT"));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403})
    void classifiesRejectionsAsPermanent(int status) {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL)).andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatThrownBy(() -> fixture.adapter.store(businessEvent()))
            .isInstanceOfSatisfying(PermanentAuditDeliveryException.class,
                failure -> assertThat(failure.category()).isEqualTo("PERMANENT_REJECTION"));
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 503})
    void classifiesThrottlingAndOwnerFailuresAsRetryable(int status) {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL)).andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatThrownBy(() -> fixture.adapter.store(businessEvent()))
            .isInstanceOf(AuditStoreException.class)
            .isNotInstanceOf(PermanentAuditDeliveryException.class);
    }

    @Test
    void classifiesTransportFailureAsRetryable() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL)).andRespond(request -> {
            throw new IOException("connection reset");
        });

        assertThatThrownBy(() -> fixture.adapter.store(businessEvent()))
            .isInstanceOf(AuditStoreException.class)
            .isNotInstanceOf(PermanentAuditDeliveryException.class);
    }

    @Test
    void readsFilteredActivityAndRestoresClientVocabulary() {
        var fixture = fixture();
        fixture.server.expect(requestTo(activityUrl(1, 2)))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(activityPage(item("CLIENT_MANAGEMENT", "SG", CLIENT_ID, "CLIENT_UPDATED",
                "SUCCEEDED")), MediaType.APPLICATION_JSON));

        Page<ClientActivitySummary> page = fixture.adapter.findClientActivity("SG", CLIENT_ID, PageRequest.of(1, 2));

        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getNumber()).isEqualTo(1);
        assertThat(page.getContent()).singleElement().satisfies(summary -> {
            assertThat(summary.eventId()).isEqualTo(EVENT_ID);
            assertThat(summary.clientId()).isEqualTo(CLIENT_ID);
            assertThat(summary.actorId()).isEqualTo(ACTOR_ID);
            assertThat(summary.action()).isEqualTo(AuditAction.UPDATE);
            assertThat(summary.outcome()).isEqualTo(AuditOutcome.SUCCESS);
            assertThat(summary.occurredAt()).isEqualTo(OCCURRED_AT);
            assertThat(summary.correlationId()).isEqualTo("correlation-2");
        });
        assertThat(fixture.registrationIds).containsExactly("user-management-audit");
    }

    @Test
    void readsConsolidatedAccountActivityFromTheClientManagementSource() {
        var fixture = fixture();
        fixture.server.expect(requestTo(activityUrl(0, 20)))
            .andRespond(withSuccess(activityPage(item("CLIENT_MANAGEMENT", "SG", CLIENT_ID, "ACCOUNT_CREATED",
                "SUCCEEDED")), MediaType.APPLICATION_JSON));

        Page<ClientActivitySummary> page = fixture.adapter.findClientActivity("SG", CLIENT_ID, PageRequest.of(0, 20));

        assertThat(page.getContent()).singleElement()
            .extracting(ClientActivitySummary::action)
            .isEqualTo(AuditAction.CREATE);
    }

    @Test
    void readsASentVerificationLinkAsClientActivity() {
        var fixture = fixture();
        fixture.server.expect(requestTo(activityUrl(0, 20)))
            .andRespond(withSuccess(activityPage(item("CLIENT_MANAGEMENT", "SG", CLIENT_ID,
                "CLIENT_VERIFICATION_LINK_SENT", "SUCCEEDED")), MediaType.APPLICATION_JSON));

        Page<ClientActivitySummary> page = fixture.adapter.findClientActivity("SG", CLIENT_ID, PageRequest.of(0, 20));

        assertThat(page.getContent()).singleElement()
            .extracting(ClientActivitySummary::action)
            .isEqualTo(AuditAction.VERIFICATION_LINK_SENT);
    }

    @Test
    void failsClosedWhenTheOwnerReturnsAnotherClientsEvent() {
        assertRejectedActivity(item("CLIENT_MANAGEMENT", "SG", UUID.randomUUID(), "CLIENT_UPDATED", "SUCCEEDED"));
    }

    @Test
    void failsClosedWhenTheOwnerReturnsAnotherLegalEntitysEvent() {
        assertRejectedActivity(item("CLIENT_MANAGEMENT", "HK", CLIENT_ID, "CLIENT_UPDATED", "SUCCEEDED"));
    }

    @Test
    void failsClosedWhenTheOwnerReturnsAnotherSourcesEvent() {
        assertRejectedActivity(item("ACCOUNT_MANAGEMENT", "SG", CLIENT_ID, "ACCOUNT_CREATED", "SUCCEEDED"));
    }

    @Test
    void failsClosedOnAnUnsupportedClientAction() {
        assertRejectedActivity(item("CLIENT_MANAGEMENT", "SG", CLIENT_ID, "CLIENT_AUTHORIZATION_CHECKED", "DENIED"));
    }

    @Test
    void reportsOwnerUnavailabilityAsAnAuditStoreFailure() {
        var fixture = fixture();
        fixture.server.expect(requestTo(activityUrl(0, 20))).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> fixture.adapter.findClientActivity("SG", CLIENT_ID, PageRequest.of(0, 20)))
            .isInstanceOf(AuditStoreException.class);
    }

    private static void assertRejectedActivity(String item) {
        var fixture = fixture();
        fixture.server.expect(requestTo(activityUrl(0, 20)))
            .andRespond(withSuccess(activityPage(item), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> fixture.adapter.findClientActivity("SG", CLIENT_ID, PageRequest.of(0, 20)))
            .isInstanceOf(AuditStoreException.class);
    }

    private static String activityUrl(int page, int size) {
        return "https://users.test/internal/v1/clients/" + CLIENT_ID + "/audit-events?page=" + page + "&size=" + size;
    }

    private static String activityPage(String item) {
        return """
            {"items":[%s],"page":1,"size":2,"totalItems":3}
            """.formatted(item);
    }

    private static String item(String source, String legalEntity, UUID clientId, String action, String outcome) {
        return """
            {"eventId":"%s","sourceService":"%s","legalEntityId":"%s","actorId":"%s","userId":null,
             "clientId":"%s","accountId":null,"action":"%s","outcome":"%s","reasonCode":null,
             "occurredAt":"2026-09-21T00:00:00Z","correlationId":"correlation-2"}
            """.formatted(EVENT_ID, source, legalEntity, ACTOR_ID, clientId, action, outcome);
    }

    private static AuditEvent businessEvent() {
        return new AuditEvent(EVENT_ID, "client-operation-1", "correlation-2", "SG", ACTOR_ID, CLIENT_ID,
            AuditAction.UPDATE, AuditOutcome.SUCCESS, OCCURRED_AT,
            new EncryptedPayload("alias/client-audit", new byte[] {1, 2, 3, 4}));
    }

    private static Fixture fixture() {
        List<String> registrationIds = new CopyOnWriteArrayList<>();
        var resolver = new RequestAttributeClientRegistrationIdResolver();
        RestClient.Builder builder = RestClient.builder().baseUrl("https://users.test")
            .requestInterceptor((request, body, execution) -> {
                registrationIds.add(resolver.resolve(request));
                return execution.execute(request, body);
            });
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        return new Fixture(new UserManagementAuditAdapter(builder.build()), server, registrationIds);
    }

    private record Fixture(UserManagementAuditAdapter adapter, MockRestServiceServer server,
        List<String> registrationIds) {
    }
}
