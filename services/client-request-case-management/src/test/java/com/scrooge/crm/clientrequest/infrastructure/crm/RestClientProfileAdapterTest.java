package com.scrooge.crm.clientrequest.infrastructure.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientrequest.domain.context.ProfileChanges;
import com.scrooge.crm.clientrequest.domain.context.ProfileUpdateException;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;

class RestClientProfileAdapterTest {

    static final String BASE = RestClientRecordsAdapterTest.BASE;
    static final ProfileChanges NEW_ADDRESS = new ProfileChanges(null, null, null, null, "10 Marina Boulevard", null, null, null, "018983");

    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    RestClientProfileAdapter adapter() {
        return new RestClientProfileAdapter(builder.build(), new CrmProperties("https://clients.test"), new ClientManagementCredentials(""), io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry.ofDefaults());
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void readsTheProfileThenPutsItBackWithOnlyTheConfirmedFieldsChangedAndTheVersionItRead() {
        RestClientRecordsAdapterTest.signedIn();
        server.expect(requestTo(BASE)).andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess(RestClientRecordsAdapterTest.client().replace("\"recordVersion\":0", "\"recordVersion\":7"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE)).andExpect(method(HttpMethod.PUT)).andExpect(header("Authorization", "Bearer agent-token"))
            .andExpect(header("X-CRM-User-Initiated", "true"))
            .andExpect(jsonPath("$.recordVersion").value(7))
            .andExpect(jsonPath("$.address").value("10 Marina Boulevard"))
            .andExpect(jsonPath("$.postalCode").value("018983"))
            .andExpect(jsonPath("$.firstName").value("Priya"))
            .andExpect(jsonPath("$.email").value("priya@example.com"))
            .andExpect(jsonPath("$.dateOfBirth").value("1990-01-15"))
            .andExpect(jsonPath("$.gender").value("FEMALE"))
            .andExpect(jsonPath("$.city").value("Singapore"))
            .andRespond(withSuccess(RestClientRecordsAdapterTest.client(), MediaType.APPLICATION_JSON));

        adapter().apply(RestClientRecordsAdapterTest.CLIENT, NEW_ADDRESS);

        server.verify();
    }

    @Test
    void mapsClientManagementAnswersToReasons() {
        RestClientRecordsAdapterTest.signedIn();
        for (HttpStatus status : new HttpStatus[] {HttpStatus.FORBIDDEN, HttpStatus.CONFLICT, HttpStatus.BAD_REQUEST}) {
            server.expect(requestTo(BASE)).andRespond(withSuccess(RestClientRecordsAdapterTest.client(), MediaType.APPLICATION_JSON));
            server.expect(requestTo(BASE)).andExpect(method(HttpMethod.PUT)).andRespond(withStatus(status));
        }
        server.expect(requestTo(BASE)).andRespond(withServerError());

        assertThat(reasonOfApplying()).isEqualTo(ProfileUpdateException.Reason.NOT_VISIBLE);
        assertThat(reasonOfApplying()).isEqualTo(ProfileUpdateException.Reason.CONFLICT);
        assertThat(reasonOfApplying()).isEqualTo(ProfileUpdateException.Reason.REJECTED);
        assertThat(reasonOfApplying()).isEqualTo(ProfileUpdateException.Reason.UNAVAILABLE);
    }

    @Test
    void withNoTokenNothingIsSent() {
        assertThatThrownBy(() -> adapter().apply(RestClientRecordsAdapterTest.CLIENT, NEW_ADDRESS)).isInstanceOfSatisfying(
            ProfileUpdateException.class, e -> assertThat(e.reason()).isEqualTo(ProfileUpdateException.Reason.UNAVAILABLE));
        server.verify();
    }

    private ProfileUpdateException.Reason reasonOfApplying() {
        try {
            adapter().apply(RestClientRecordsAdapterTest.CLIENT, NEW_ADDRESS);
        } catch (ProfileUpdateException e) {
            return e.reason();
        }
        throw new AssertionError("expected the update to fail");
    }
}
