package com.scrooge.crm.meetingcopilot.infrastructure.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionStatus;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionType;
import com.scrooge.crm.meetingcopilot.infrastructure.config.TransactionProperties;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

/**
 * The real transaction-service adapter against a MOCKED transaction service and token endpoint (the
 * real ones are never called in the suite). It proves what the adapter sends - the service credential,
 * never the Agent's token - and how every way the source can go wrong is mapped; it says nothing about
 * the real service, which is what the live journeys against the local stand-in are for.
 */
class RestTransactionQueryAdapterTest {

    private static final Instant NOW = Instant.parse("2026-10-05T01:00:00Z");
    private static final Instant SINCE = Instant.parse("2026-07-07T01:00:00Z");
    private static final UUID CLIENT_ID = UUID.randomUUID();
    private static final String SECRET = "s3cret-value";
    private static final String TOKEN_URL = "https://idp.test/oauth2/token";

    private final TransactionProperties properties = new TransactionProperties(
            "https://bank.test", TOKEN_URL, "copilot-service", SECRET, "transaction-management/read");

    private final RestClient.Builder bankBuilder = RestClient.builder().baseUrl("https://bank.test");
    private final RestClient.Builder tokenBuilder = RestClient.builder();
    private final MockRestServiceServer bank = MockRestServiceServer.bindTo(bankBuilder).build();
    private final MockRestServiceServer idp = MockRestServiceServer.bindTo(tokenBuilder).build();
    private final MachineTokenProvider tokens =
            new MachineTokenProvider(tokenBuilder.build(), properties, Clock.fixed(NOW, ZoneOffset.UTC));
    private final RestTransactionQueryAdapter adapter = new RestTransactionQueryAdapter(bankBuilder.build(), properties, tokens);

    private void expectToken(String token) {
        idp.expect(requestTo(TOKEN_URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Basic "
                        + Base64.getEncoder().encodeToString(("copilot-service:" + SECRET).getBytes(StandardCharsets.UTF_8))))
                .andRespond(withSuccess("{\"access_token\":\"" + token + "\",\"expires_in\":3600,\"token_type\":\"Bearer\"}", MediaType.APPLICATION_JSON));
    }

    private void expectBankRead(String bearer, ResponseCreator response) {
        bank.expect(requestTo(containsString("/internal/v1/clients/" + CLIENT_ID + "/transactions")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer " + bearer))
                .andRespond(response);
    }

    @Test
    void readsWithTheServiceCredentialAndMapsOnlyRowsItUnderstandsInsideTheWindow() {
        expectToken("tok-1");
        expectBankRead("tok-1", withSuccess("""
                {"items":[
                  {"transactionId":"10000000-0000-4000-8000-000000000001","clientId":"%1$s","transactionType":"DEPOSIT","amount":1000.00,
                   "transactionDate":"2026-09-13T09:00:00Z","status":"COMPLETED"},
                  {"transactionId":"10000000-0000-4000-8000-000000000002","clientId":"%1$s","transactionType":"WITHDRAWAL","amount":120.50,
                   "transactionDate":"2026-09-13T14:30:00Z","status":"PENDING"},
                  {"transactionId":"10000000-0000-4000-8000-000000000003","clientId":"%1$s","transactionType":"TRANSFER","amount":5.00,
                   "transactionDate":"2026-09-14T09:00:00Z","status":"COMPLETED"},
                  {"transactionId":"10000000-0000-4000-8000-000000000004","clientId":"%1$s","transactionType":"DEPOSIT","amount":9.00,
                   "transactionDate":"2026-01-01T09:00:00Z","status":"COMPLETED"}],
                 "page":0,"size":100,"totalItems":4,"totalPages":1}
                """.formatted(CLIENT_ID), MediaType.APPLICATION_JSON));

        List<TransactionSummary> rows = adapter.summarize(CLIENT_ID, SINCE);

        // TRANSFER is not in the contract this module reads: skipped, not coerced. The January row is outside the window.
        assertThat(rows).extracting(TransactionSummary::type, TransactionSummary::amount, TransactionSummary::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(TransactionType.DEPOSIT, new BigDecimal("1000.00"), TransactionStatus.COMPLETED),
                        org.assertj.core.groups.Tuple.tuple(TransactionType.WITHDRAWAL, new BigDecimal("120.50"), TransactionStatus.PENDING));
        bank.verify();
        idp.verify();
    }

    @Test
    void theTokenIsCachedSoTwoReadsAskTheTokenEndpointOnce() {
        idp.expect(once(), requestTo(TOKEN_URL)).andRespond(withSuccess("{\"access_token\":\"tok-1\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        expectBankRead("tok-1", withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));
        expectBankRead("tok-1", withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));

        adapter.summarize(CLIENT_ID, SINCE);
        adapter.summarize(CLIENT_ID, SINCE);

        idp.verify();
        bank.verify();
    }

    @Test
    void aTokenTheServiceRejectsIsReplacedOnceAndTheReadThenSucceeds() {
        expectToken("stale");
        expectBankRead("stale", withStatus(HttpStatus.UNAUTHORIZED));
        expectToken("fresh");
        expectBankRead("fresh", withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));

        assertThat(adapter.summarize(CLIENT_ID, SINCE)).isEmpty();

        idp.verify();
        bank.verify();
    }

    @Test
    void everyWayTheServiceCanFailIsAnUnavailableSourceWithAnAgentSafeReasonAndNoSecretInTheError() {
        record Case(ResponseCreator response, Reason reason) {
        }
        for (Case c : List.of(
                new Case(withStatus(HttpStatus.FORBIDDEN), Reason.PERMISSION_MISSING),
                new Case(withStatus(HttpStatus.TOO_MANY_REQUESTS), Reason.RATE_LIMITED),
                new Case(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("{\"detail\":\"" + SECRET + " leaked\"}"), Reason.PROVIDER_ERROR),
                new Case(withException(new IOException("connect timed out to https://bank.test with " + SECRET)), Reason.TIMED_OUT))) {
            bank.reset();
            idp.reset();
            expectToken("tok-" + c.reason());
            expectBankRead("tok-" + c.reason(), c.response());

            assertThatThrownBy(() -> adapter.summarize(CLIENT_ID, SINCE))
                    .as(c.reason().name())
                    .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                        assertThat(e.reason()).isEqualTo(c.reason());
                        // What reaches logs and audit events: never the secret, a token, or a response body.
                        assertThat(e.getMessage()).doesNotContain(SECRET).doesNotContain("tok-");
                    });
            tokens.invalidate();
        }
    }

    @Test
    void aTokenEndpointThatRejectsTheCredentialIsReportedWithoutEchoingIt() {
        idp.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("{\"error\":\"invalid_client\"}"));

        assertThatThrownBy(() -> adapter.summarize(CLIENT_ID, SINCE))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                    assertThat(e.reason()).isEqualTo(Reason.PROVIDER_ERROR);
                    assertThat(e.getMessage()).doesNotContain(SECRET).doesNotContain("invalid_client");
                });
    }

    @Test
    void anUnconfiguredServiceIsNotAvailableAndReadsAsNotConnectedWithoutAnyHttp() {
        TransactionProperties off = new TransactionProperties(null, null, null, null, null);
        RestTransactionQueryAdapter unconfigured = new RestTransactionQueryAdapter(
                RestClient.builder().build(), off, new MachineTokenProvider(RestClient.builder().build(), off, Clock.fixed(NOW, ZoneOffset.UTC)));

        assertThat(unconfigured.isAvailable()).isFalse();
        assertThatThrownBy(() -> unconfigured.summarize(CLIENT_ID, SINCE))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NOT_CONNECTED));
    }
}
