package com.scrooge.crm.clientmanagement.infrastructure.accountmanagement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class AccountManagementAdapterTest {

    @Test
    void requestsTheMachineAccountSummaryContract() {
        var builder = RestClient.builder().baseUrl("http://accounts");
        var server = MockRestServiceServer.bindTo(builder).build();
        var adapter = new AccountManagementAdapter(builder.build());
        var clientId = UUID.randomUUID();
        server.expect(once(), requestTo("http://accounts/internal/v1/client-account-summaries/" + clientId))
            .andExpect(method(HttpMethod.GET))
            .andExpect(header("X-Legal-Entity-ID", "SG"))
            .andRespond(withSuccess(
                """
                    {"clientId":"%s","activeAccountCount":2}
                    """.formatted(clientId),
                MediaType.APPLICATION_JSON
            ));

        var result = adapter.getAccountSummary(clientId, "SG");

        assertThat(result.clientId()).isEqualTo(clientId);
        assertThat(result.activeAccountCount()).isEqualTo(2);
        server.verify();
    }
}
