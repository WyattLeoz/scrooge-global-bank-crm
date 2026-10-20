package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadAction;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutcome;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Proves transaction read events use Client Management's existing audit machine identity and envelope. */
class UserManagementTransactionAuditAdapterTest {

    private static final UUID EVENT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CLIENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID ACCOUNT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final String ACTOR_ID = "44444444-4444-4444-8444-444444444444";
    private static final Instant OCCURRED_AT = Instant.parse("2026-09-21T00:00:00Z");
    private static final String INGEST_URL = "https://users.test/internal/v1/audit-events";

    @Test
    void sendsTheExactCanonicalSuccessfulDetailEnvelopeUsingClientManagementIdentity() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().json("""
                {
                  "schemaVersion": 1,
                  "eventId": "11111111-1111-4111-8111-111111111111",
                  "idempotencyKey": "transaction-read:op-1",
                  "legalEntityId": "SG",
                  "correlationId": "correlation-1",
                  "actorId": "44444444-4444-4444-8444-444444444444",
                  "clientId": "22222222-2222-4222-8222-222222222222",
                  "accountId": "33333333-3333-4333-8333-333333333333",
                  "transactionId": "55555555-5555-4555-8555-555555555555",
                  "action": "TRANSACTION_READ",
                  "outcome": "SUCCEEDED",
                  "occurredAt": "2026-09-21T00:00:00Z"
                }
                """, JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED));

        fixture.adapter.deliver(detailEvent(TransactionReadAuditOutcome.SUCCEEDED, null), "SG");

        fixture.server.verify();
        assertThat(fixture.registrationIds).containsExactly("user-management-audit");
    }

    @Test
    void collectionReadCarriesNoAccountIdentifierAndNoAmountOrDescription() {
        TransactionReadAuditOutbox event = new TransactionReadAuditOutbox(EVENT_ID, "transaction-read:op-1",
            "correlation-1", ACTOR_ID, CLIENT_ID, null, null, "SG", TransactionReadAction.TRANSACTIONS_LISTED,
            TransactionReadAuditOutcome.SUCCEEDED, null, OCCURRED_AT);
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL))
            .andExpect(content().json("""
                {
                  "schemaVersion": 1,
                  "eventId": "11111111-1111-4111-8111-111111111111",
                  "idempotencyKey": "transaction-read:op-1",
                  "legalEntityId": "SG",
                  "correlationId": "correlation-1",
                  "actorId": "44444444-4444-4444-8444-444444444444",
                  "clientId": "22222222-2222-4222-8222-222222222222",
                  "action": "TRANSACTIONS_LISTED",
                  "outcome": "SUCCEEDED",
                  "occurredAt": "2026-09-21T00:00:00Z"
                }
                """, JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED));

        fixture.adapter.deliver(event, "SG");

        fixture.server.verify();
    }

    @Test
    void deniedReadCarriesItsReasonCategory() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL))
            .andExpect(content().json("""
                {
                  "schemaVersion": 1,
                  "eventId": "11111111-1111-4111-8111-111111111111",
                  "idempotencyKey": "transaction-read:op-1",
                  "legalEntityId": "SG",
                  "correlationId": "correlation-1",
                  "actorId": "44444444-4444-4444-8444-444444444444",
                  "clientId": "22222222-2222-4222-8222-222222222222",
                  "accountId": "33333333-3333-4333-8333-333333333333",
                  "transactionId": "55555555-5555-4555-8555-555555555555",
                  "action": "TRANSACTION_READ",
                  "outcome": "DENIED",
                  "reasonCode": "CLIENT_UNAVAILABLE",
                  "occurredAt": "2026-09-21T00:00:00Z"
                }
                """, JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED));

        fixture.adapter.deliver(detailEvent(TransactionReadAuditOutcome.DENIED, "CLIENT_UNAVAILABLE"), "SG");

        fixture.server.verify();
    }

    @Test
    void unresolvedDetailDenialCarriesOnlyTheTransactionIdentifier() {
        TransactionReadAuditOutbox event = new TransactionReadAuditOutbox(EVENT_ID, "transaction-read:op-1",
            "correlation-1", ACTOR_ID, null, null,
            UUID.fromString("55555555-5555-4555-8555-555555555555"), "SG", TransactionReadAction.TRANSACTION_READ,
            TransactionReadAuditOutcome.DENIED, "RESOURCE_UNAVAILABLE", OCCURRED_AT);
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL))
            .andExpect(content().json("""
                {
                  "schemaVersion": 1,
                  "eventId": "11111111-1111-4111-8111-111111111111",
                  "idempotencyKey": "transaction-read:op-1",
                  "legalEntityId": "SG",
                  "correlationId": "correlation-1",
                  "actorId": "44444444-4444-4444-8444-444444444444",
                  "transactionId": "55555555-5555-4555-8555-555555555555",
                  "action": "TRANSACTION_READ",
                  "outcome": "DENIED",
                  "reasonCode": "RESOURCE_UNAVAILABLE",
                  "occurredAt": "2026-09-21T00:00:00Z"
                }
                """, JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED));

        fixture.adapter.deliver(event, "SG");

        fixture.server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 201})
    void acceptsNewAndIdenticalReplayResponses(int status) {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL)).andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatNoException().isThrownBy(
            () -> fixture.adapter.deliver(detailEvent(TransactionReadAuditOutcome.SUCCEEDED, null), "SG"));
    }

    @Test
    void classifiesContentConflictAsPermanentIntegrityFailure() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL)).andRespond(withStatus(HttpStatus.CONFLICT));

        assertThatThrownBy(
            () -> fixture.adapter.deliver(detailEvent(TransactionReadAuditOutcome.SUCCEEDED, null), "SG"))
            .isInstanceOfSatisfying(PermanentAuditDeliveryException.class,
                failure -> assertThat(failure.category()).isEqualTo("INTEGRITY_CONFLICT"));
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 503})
    void classifiesThrottlingAndOwnerFailuresAsRetryable(int status) {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL)).andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatThrownBy(
            () -> fixture.adapter.deliver(detailEvent(TransactionReadAuditOutcome.SUCCEEDED, null), "SG"))
            .isInstanceOf(AuditStoreException.class)
            .isNotInstanceOf(PermanentAuditDeliveryException.class);
    }

    @Test
    void classifiesTransportFailureAsRetryable() {
        var fixture = fixture();
        fixture.server.expect(requestTo(INGEST_URL)).andRespond(request -> {
            throw new IOException("connection reset");
        });

        assertThatThrownBy(
            () -> fixture.adapter.deliver(detailEvent(TransactionReadAuditOutcome.SUCCEEDED, null), "SG"))
            .isInstanceOf(AuditStoreException.class)
            .isNotInstanceOf(PermanentAuditDeliveryException.class);
    }

    private static TransactionReadAuditOutbox detailEvent(TransactionReadAuditOutcome outcome, String reason) {
        return new TransactionReadAuditOutbox(EVENT_ID, "transaction-read:op-1", "correlation-1", ACTOR_ID,
            CLIENT_ID, ACCOUNT_ID, UUID.fromString("55555555-5555-4555-8555-555555555555"), "SG",
            TransactionReadAction.TRANSACTION_READ, outcome, reason, OCCURRED_AT);
    }

    private static Fixture fixture() {
        List<String> registrationIds = new ArrayList<>();
        var resolver = new RequestAttributeClientRegistrationIdResolver();
        RestClient.Builder builder = RestClient.builder().baseUrl("https://users.test")
            .requestInterceptor((request, body, execution) -> {
                registrationIds.add(resolver.resolve(request));
                return execution.execute(request, body);
            });
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        return new Fixture(new UserManagementTransactionAuditAdapter(builder.build()), server, registrationIds);
    }

    private record Fixture(
        UserManagementTransactionAuditAdapter adapter,
        MockRestServiceServer server,
        List<String> registrationIds
    ) {
    }
}
