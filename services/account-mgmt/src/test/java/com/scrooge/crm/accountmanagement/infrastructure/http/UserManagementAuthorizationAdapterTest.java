package com.scrooge.crm.accountmanagement.infrastructure.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.accountmanagement.domain.RequestActor;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class UserManagementAuthorizationAdapterTest {

	@Test
	void sendsTokenClaimsWithoutForwardingTheHumanBearerToken() {
		var builder = RestClient.builder().baseUrl("http://users");
		var server = MockRestServiceServer.bindTo(builder).build();
		var adapter = new UserManagementAuthorizationAdapter(builder.build());
		var userId = UUID.randomUUID();
		server.expect(once(), requestTo("http://users/internal/v1/authorization-checks"))
				.andExpect(method(HttpMethod.POST)).andExpect(headerDoesNotExist("Authorization"))
				.andExpect(content()
						.json("""
								{"subject":"sub","originJti":"family","authTime":"2026-09-20T10:00:00Z","activityEligible":true,"userInitiated":true}
								"""))
				.andRespond(withSuccess(
						"""
								{"granted":true,"userId":"%s","role":"AGENT","accountStatus":"ACTIVE","denialReason":null,"checkedAt":"2026-09-20T10:00:01Z"}
								"""
								.formatted(userId),
						MediaType.APPLICATION_JSON));

		var request = new RequestActor("sub", "family", Instant.parse("2026-09-20T10:00:00Z"), "SG", "human", true);
		var result = adapter.authorize(request, true);

		assertEquals(userId, result.userId());
		server.verify();
	}
}
