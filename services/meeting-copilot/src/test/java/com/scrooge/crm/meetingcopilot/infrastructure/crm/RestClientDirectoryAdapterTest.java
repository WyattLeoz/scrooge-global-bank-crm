package com.scrooge.crm.meetingcopilot.infrastructure.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.access.CrmUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.ClientContact;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * CRM context against MOCKED client-management and account-management (the
 * real services are never called in the suite). The response bodies carry the
 * full set of fields the real {@code ClientResponse} has - including the ones
 * that must never reach the model - so the masking is proven, not assumed.
 */
class RestClientDirectoryAdapterTest {

    private static final Instant NOW = Instant.parse("2026-10-05T01:00:00Z");
    private static final UUID CLIENT_ID = UUID.randomUUID();
    private static final String CLIENT_URL = "http://client-management.test/api/v1/clients/" + CLIENT_ID;
    private static final String ACTIVITY_URL = CLIENT_URL + "/activity?page=0&size=20";
    private static final String ACCOUNTS_URL = "http://account-management.test/api/v1/clients/" + CLIENT_ID + "/accounts?page=0&size=20";

    /** Every field of the real client response, with synthetic values - including the private ones. */
    private static final String CLIENT_JSON = """
            {"clientId":"%s","legalEntityId":"SG-TEST","owningAgentId":"8d6648bb-8a15-4b44-9a82-ca5f8d34beb1",
             "firstName":"Amelia","lastName":"Tan","dateOfBirth":"1990-01-15","gender":"Female",
             "email":"amelia.tan@example.test","phoneNumber":"+6581234567",
             "address":"10 Marina Boulevard, Tower 2","city":"Singapore","state":"SG","country":"Singapore","postalCode":"018983",
             "lifecycle":"ACTIVE","verificationStatus":"APPROVED","verificationFailureReason":null,
             "nricMasked":"S****345I","recordVersion":3,
             "createdAt":"2026-09-30T08:00:00Z","updatedAt":"2026-10-02T08:00:00Z"}
            """.formatted(CLIENT_ID);

    private final RestClient.Builder clientBuilder = RestClient.builder().baseUrl("http://client-management.test");
    private final RestClient.Builder accountBuilder = RestClient.builder().baseUrl("http://account-management.test");
    private final MockRestServiceServer clientServer = MockRestServiceServer.bindTo(clientBuilder).build();
    private final MockRestServiceServer accountServer = MockRestServiceServer.bindTo(accountBuilder).build();
    private final RestClientDirectoryAdapter adapter = new RestClientDirectoryAdapter(
            Clock.fixed(NOW, ZoneOffset.UTC), clientBuilder.build(), accountBuilder.build());

    @Test
    void gatherMapsProfileActivityAndAccountsAndLeavesEveryPrivateFieldOut() {
        clientServer.expect(requestTo(CLIENT_URL)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(CLIENT_JSON, MediaType.APPLICATION_JSON));
        clientServer.expect(requestTo(ACTIVITY_URL)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"items":[
                          {"eventId":"11111111-1111-4111-8111-111111111111","action":"READ","outcome":"SUCCESS",
                           "description":"Viewed client profile","occurredAt":"2026-10-04T09:00:00Z"},
                          {"eventId":"22222222-2222-4222-8222-222222222222","action":"UPDATE","outcome":"SUCCESS",
                           "description":"Updated client profile","occurredAt":"2026-10-02T08:00:00Z"},
                          {"eventId":"33333333-3333-4333-8333-333333333333","action":"UPDATE","outcome":"FAILED",
                           "description":"Update rejected","occurredAt":"2026-10-01T08:00:00Z"}
                        ],"page":{"page":0,"size":20,"totalElements":3,"totalPages":1,"hasNext":false,"hasPrevious":false}}
                        """, MediaType.APPLICATION_JSON));
        accountServer.expect(requestTo(ACCOUNTS_URL)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"items":[{"accountId":"44444444-4444-4444-8444-444444444444","clientId":"%s","accountType":"Savings",
                          "accountStatus":"Active","openingDate":"2026-09-30","initialDeposit":1000.00,"currency":"SGD",
                          "branchId":"BR-1","createdAt":"2026-09-30T08:00:00Z","recordVersion":1}],
                         "page":0,"size":20,"totalElements":1,"totalPages":1}
                        """.formatted(CLIENT_ID), MediaType.APPLICATION_JSON));

        List<ContextCandidate> candidates = adapter.gather(CLIENT_ID);

        assertThat(candidates).extracting(ContextCandidate::sourceRef).containsExactly(
                "client/" + CLIENT_ID,
                "activity/22222222-2222-4222-8222-222222222222",
                "account/44444444-4444-4444-8444-444444444444");

        ContextCandidate profile = candidates.get(0);
        assertThat(profile.sourceKind()).isEqualTo(SourceKind.CRM_PROFILE);
        assertThat(profile.occurredAt()).isEqualTo(NOW);
        assertThat(profile.content())
                .contains("Amelia Tan").contains("ACTIVE").contains("APPROVED").contains("Client since 2026-09-30");

        // Non-READ, successful activity only, with its real event time.
        assertThat(candidates.get(1).sourceKind()).isEqualTo(SourceKind.CRM_INTERACTION);
        assertThat(candidates.get(1).occurredAt()).isEqualTo(Instant.parse("2026-10-02T08:00:00Z"));
        assertThat(candidates.get(1).content()).contains("UPDATE").contains("Updated client profile");

        assertThat(candidates.get(2).content())
                .contains("Savings").contains("Active").contains("2026-09-30").contains("1000.00 SGD");

        // Masking: nothing the Agent does not need to prepare ever becomes model-facing text.
        String everythingTheModelCouldSee = String.join("\n", candidates.stream().map(ContextCandidate::content).toList());
        assertThat(everythingTheModelCouldSee)
                .doesNotContain("amelia.tan@example.test")
                .doesNotContain("+6581234567")
                .doesNotContain("Marina Boulevard")
                .doesNotContain("018983")
                .doesNotContain("S****345I")
                .doesNotContain("1990-01-15");

        clientServer.verify();
        accountServer.verify();
    }

    @Test
    void gatherIsEmptyWhenClientManagementDoesNotShowTheClientToThisAgent() {
        clientServer.expect(requestTo(CLIENT_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        // Nothing further is requested: no activity, no accounts for a client that is not theirs.
        assertThat(adapter.gather(CLIENT_ID)).isEmpty();
        clientServer.verify();
        accountServer.verify();
    }

    @Test
    void gatherKeepsTheProfileWhenActivityAndAccountsCannotBeRead() {
        clientServer.expect(requestTo(CLIENT_URL)).andRespond(withSuccess(CLIENT_JSON, MediaType.APPLICATION_JSON));
        clientServer.expect(requestTo(ACTIVITY_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        accountServer.expect(requestTo(ACCOUNTS_URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(adapter.gather(CLIENT_ID)).extracting(ContextCandidate::sourceRef).containsExactly("client/" + CLIENT_ID);
    }

    @Test
    void gatherStatesThereAreNoAccountsRatherThanSayingNothing() {
        clientServer.expect(requestTo(CLIENT_URL)).andRespond(withSuccess(CLIENT_JSON, MediaType.APPLICATION_JSON));
        clientServer.expect(requestTo(ACTIVITY_URL)).andRespond(withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));
        accountServer.expect(requestTo(ACCOUNTS_URL)).andRespond(withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));

        assertThat(adapter.gather(CLIENT_ID)).extracting(ContextCandidate::content)
                .contains("No accounts are on record for this client.");
    }

    @Test
    void aProfileThatCannotBeReadIsAFailureNotAnEmptyAnswer() {
        clientServer.expect(requestTo(CLIENT_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> adapter.gather(CLIENT_ID)).isInstanceOf(CrmUnavailableException.class);
    }

    @Test
    void contactCarriesTheNameAndTheRegisteredEmail() {
        clientServer.expect(requestTo(CLIENT_URL)).andRespond(withSuccess(CLIENT_JSON, MediaType.APPLICATION_JSON));

        assertThat(adapter.contact(CLIENT_ID)).contains(new ClientContact("Amelia Tan", "amelia.tan@example.test"));
    }

    @Test
    void contactIsEmptyWhenClientManagementRefusesThisAgent() {
        clientServer.expect(requestTo(CLIENT_URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThat(adapter.contact(CLIENT_ID)).isEmpty();
    }
}
