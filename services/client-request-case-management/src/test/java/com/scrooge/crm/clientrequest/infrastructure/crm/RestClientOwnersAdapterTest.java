package com.scrooge.crm.clientrequest.infrastructure.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientrequest.domain.handover.ClientOwnersPort;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;

class RestClientOwnersAdapterTest {

    static final String SEEN = "11111111-1111-4111-8111-111111111111";
    static final String HIDDEN = "33333333-3333-4333-8333-333333333333";
    static final UUID NEW_AGENT = UUID.fromString("44444444-4444-4444-8444-444444444444");

    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    ClientOwnersPort adapter() {
        return new RestClientOwnersAdapter(builder.build(), new CrmProperties("https://clients.test"), new ClientManagementCredentials(""), io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry.ofDefaults());
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void readsEachClientsAgentAsTheCallerAndLeavesOutClientsTheyCannotSeeOrThatAreNotIds() {
        RestClientRecordsAdapterTest.signedIn();
        server.expect(requestTo("https://clients.test/api/v1/clients/" + SEEN)).andExpect(header("Authorization", "Bearer agent-token"))
            .andRespond(withSuccess("{\"clientId\":\"" + SEEN + "\",\"owningAgentId\":\"" + NEW_AGENT + "\",\"firstName\":\"Priya\"}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://clients.test/api/v1/clients/" + HIDDEN)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        Map<String, UUID> owners = adapter().owners(new LinkedHashSet<>(List.of(SEEN, HIDDEN, "CLI-2001")));

        assertThat(owners).containsExactly(Map.entry(SEEN, NEW_AGENT));
        server.verify();
    }

    @Test
    void anUnreachableClientManagementOrNoTokenIsUnavailable() {
        RestClientRecordsAdapterTest.signedIn();
        server.expect(requestTo("https://clients.test/api/v1/clients/" + SEEN)).andRespond(withServerError());
        assertThatThrownBy(() -> adapter().owners(List.of(SEEN))).isInstanceOf(ClientOwnersPort.Unavailable.class);

        RequestContextHolder.resetRequestAttributes();
        assertThatThrownBy(() -> adapter().owners(List.of(SEEN))).isInstanceOf(ClientOwnersPort.Unavailable.class);
    }
}
