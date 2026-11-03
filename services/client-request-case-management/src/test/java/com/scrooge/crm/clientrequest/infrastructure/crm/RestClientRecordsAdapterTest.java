package com.scrooge.crm.clientrequest.infrastructure.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientrequest.domain.context.ClientRecords;
import com.scrooge.crm.clientrequest.domain.context.ClientRecordsException;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Response bodies copy the field names of Client Management's ClientResponse, AccountPageResponse and TransactionPageResponse. */
class RestClientRecordsAdapterTest {

    static final UUID CLIENT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    static final UUID ACCOUNT = UUID.fromString("22222222-2222-4222-8222-222222222222");
    static final Instant SINCE = Instant.parse("2026-07-24T04:00:00Z");
    static final String BASE = "https://clients.test/api/v1/clients/" + CLIENT;

    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    RestClientRecordsAdapter adapter(String localIdentity) {
        return new RestClientRecordsAdapter(builder.build(), new CrmProperties("https://clients.test"),
            new ClientManagementCredentials(localIdentity), io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry.ofDefaults());
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    static void signedIn() {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer agent-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    static String client() {
        return """
            {"clientId":"%s","legalEntityId":"sg","owningAgentId":"a1","firstName":"Priya","lastName":"Nair",
             "dateOfBirth":"1990-01-15","gender":"FEMALE","email":"priya@example.com","phoneNumber":"+6591234567",
             "address":"8 Sengkang East Way","city":"Singapore","state":"Singapore","country":"Singapore",
             "postalCode":"548595","lifecycle":"ACTIVE","verificationStatus":"APPROVED","recordVersion":0,
             "verifiedProfileVersion":0,"createdAt":"2024-01-02T03:04:05Z","updatedAt":"2026-10-01T00:00:00Z"}""".formatted(CLIENT);
    }

    static String accounts() {
        return """
            {"items":[{"accountId":"%s","clientId":"%s","accountType":"Checking","accountStatus":"Active",
              "openingDate":"2024-01-02","initialDeposit":500.0000,"currency":"SGD","branchId":"SG-CBD-01",
              "createdAt":"2024-01-02T03:04:05Z","recordVersion":0}],"page":0,"size":100,"totalElements":1,"totalPages":1}"""
            .formatted(ACCOUNT, CLIENT);
    }

    static String transactions(String amount, boolean hasNext) {
        return """
            {"items":[{"transactionId":"%s","sourceSystem":"DEMO","bankTransactionId":"DEMO-1","clientId":"%s","accountId":"%s",
              "type":"WITHDRAWAL","amount":%s,"currency":"SGD","occurredAt":"2026-10-12T11:42:00Z","status":"COMPLETED",
              "sourceUpdatedAt":"2026-10-12T11:42:00Z","importedAt":"2026-10-22T00:00:00Z"}],
             "page":{"page":0,"size":100,"totalElements":2,"totalPages":2,"hasNext":%s,"hasPrevious":false}}"""
            .formatted(UUID.randomUUID(), CLIENT, ACCOUNT, amount, hasNext);
    }

    @Test
    void readsProfileAccountsAndEveryPageOfRecentTransactionsAsTheAgent() {
        signedIn();
        server.expect(requestTo(BASE)).andExpect(header("Authorization", "Bearer agent-token"))
            .andExpect(header("X-CRM-User-Initiated", "true")).andRespond(withSuccess(client(), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/accounts?page=0&size=100")).andRespond(withSuccess(accounts(), MediaType.APPLICATION_JSON));
        server.expect(requestTo(org.hamcrest.Matchers.startsWith(BASE + "/transactions?page=0")))
            .andExpect(queryParam("from", SINCE.toString())).andExpect(queryParam("sort", "occurredAt,desc"))
            .andRespond(withSuccess(transactions("89.9000", true), MediaType.APPLICATION_JSON));
        server.expect(requestTo(org.hamcrest.Matchers.startsWith(BASE + "/transactions?page=1")))
            .andRespond(withSuccess(transactions("6.2000", false), MediaType.APPLICATION_JSON));

        ClientRecords records = adapter("").load(CLIENT, SINCE);

        server.verify();
        assertThat(records.profile().firstName()).isEqualTo("Priya");
        assertThat(records.accounts()).singleElement().extracting(ClientRecords.Account::accountType).isEqualTo("Checking");
        assertThat(records.transactions()).extracting(ClientRecords.Transaction::amount)
            .usingElementComparator(BigDecimal::compareTo).containsExactly(new BigDecimal("89.90"), new BigDecimal("6.20"));
        assertThat(records.moreTransactions()).isFalse();
    }

    @Test
    void stopsAfterThreePagesAndSaysThereIsMore() {
        signedIn();
        server.expect(requestTo(BASE)).andRespond(withSuccess(client(), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/accounts?page=0&size=100")).andRespond(withSuccess(accounts(), MediaType.APPLICATION_JSON));
        server.expect(ExpectedCount.times(3), requestTo(org.hamcrest.Matchers.startsWith(BASE + "/transactions")))
            .andRespond(withSuccess(transactions("1.0000", true), MediaType.APPLICATION_JSON));

        assertThat(adapter("").load(CLIENT, SINCE).moreTransactions()).isTrue();
        server.verify();
    }

    @Test
    void forbiddenOrMissingMeansNotVisibleAndErrorsMeanUnavailable() {
        signedIn();
        server.expect(requestTo(BASE)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(BASE)).andRespond(withServerError());

        assertThatThrownBy(() -> adapter("").load(CLIENT, SINCE)).isInstanceOfSatisfying(ClientRecordsException.class,
            e -> assertThat(e.reason()).isEqualTo(ClientRecordsException.Reason.NOT_VISIBLE));
        assertThatThrownBy(() -> adapter("").load(CLIENT, SINCE)).isInstanceOfSatisfying(ClientRecordsException.class,
            e -> assertThat(e.reason()).isEqualTo(ClientRecordsException.Reason.UNAVAILABLE));
    }

    @Test
    void aLocalIdentityReplacesTheMockSignInTokenInLocalTesting() {
        signedIn();
        server.expect(requestTo(BASE)).andExpect(header("X-CRM-Local-Identity", "agent.active-assigned"))
            .andExpect(request -> assertThat(request.getHeaders().containsHeader("Authorization")).isFalse())
            .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> adapter("agent.active-assigned").load(CLIENT, SINCE)).isInstanceOf(ClientRecordsException.class);
        server.verify();
    }

    @Test
    void withoutATokenOnlyALocalIdentityCanBeUsed() {
        assertThatThrownBy(() -> adapter("").load(CLIENT, SINCE)).isInstanceOf(ClientRecordsException.class);

        server.expect(requestTo(BASE)).andExpect(header("X-CRM-Local-Identity", "agent.active-assigned"))
            .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> adapter("agent.active-assigned").load(CLIENT, SINCE)).isInstanceOf(ClientRecordsException.class);
        server.verify();
    }
}
