package com.scrooge.crm.accountmanagement.infrastructure.http;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.accountmanagement.domain.AuthorizedActor;
import com.scrooge.crm.accountmanagement.domain.RequestActor;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ClientServiceAdapterTest {

	@Test
	void eligibilityUsesTheAuthoritativeUserIdAndNeverForwardsTheHumanToken() {
		var builder = RestClient.builder().baseUrl("http://clients");
		var server = MockRestServiceServer.bindTo(builder).build();
		var adapter = new ClientServiceAdapter(builder.build());
		var clientId = UUID.randomUUID();
		var userId = UUID.randomUUID();
		server.expect(once(), requestTo("http://clients/internal/v1/client-eligibility-checks"))
				.andExpect(method(HttpMethod.POST)).andExpect(header("X-Correlation-ID", "corr"))
				.andExpect(headerDoesNotExist("Authorization")).andExpect(content().json("""
						{"clientId":"%s","requestingActorId":"%s","legalEntityId":"SG"}
						""".formatted(clientId, userId))).andRespond(withSuccess("""
						{"eligible":true,"reason":null,"checkedAt":"2026-09-20T10:00:01Z"}
						""", MediaType.APPLICATION_JSON));

		var request = new RequestActor("sub", "family", Instant.parse("2026-09-20T10:00:00Z"), "SG",
				"human-secret-token", true);
		var result = adapter.checkEligibility(clientId, new AuthorizedActor(userId, "AGENT", "ACTIVE", request),
				"corr");

		assertTrue(result.eligible());
		server.verify();
	}
}
