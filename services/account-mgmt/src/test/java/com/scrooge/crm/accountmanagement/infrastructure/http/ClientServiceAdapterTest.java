package com.scrooge.crm.accountmanagement.infrastructure.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.accountmanagement.domain.AccountException;
import com.scrooge.crm.accountmanagement.domain.AuthorizedActor;
import com.scrooge.crm.accountmanagement.domain.ClientCoordinationPort.ClientAction;
import com.scrooge.crm.accountmanagement.domain.RequestActor;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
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

	private static final UUID CLIENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
	private static final UUID USER_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
	private static final UUID RESERVATION_ID = UUID.fromString("66666666-6666-4666-8666-666666666666");

	@Test
	void reservationCarriesTheIdempotencyKeyAndA30SecondLease() {
		var fixture = fixture();
		fixture.server.expect(once(), requestTo("http://clients/internal/v1/client-lifecycle-reservations"))
				.andExpect(method(HttpMethod.POST)).andExpect(header("Idempotency-Key", "op-1"))
				.andExpect(header("X-Correlation-ID", "corr")).andExpect(headerDoesNotExist("Authorization"))
				.andExpect(content().json("""
						{"clientId":"%s","requestingActorId":"%s","legalEntityId":"SG","leaseDurationSeconds":30}
						""".formatted(CLIENT_ID, USER_ID), org.springframework.test.json.JsonCompareMode.STRICT))
				.andRespond(withSuccess("""
						{"reservationId":"%s","status":"ACQUIRED","expiresAt":"2026-09-20T10:00:30Z"}
						""".formatted(RESERVATION_ID), MediaType.APPLICATION_JSON));

		var reservation = fixture.adapter.acquireReservation(CLIENT_ID, actor(), "op-1", "corr");

		assertEquals(RESERVATION_ID, reservation.reservationId());
		assertEquals("ACQUIRED", reservation.status());
		fixture.server.verify();
	}

	@Test
	void commitAndReleaseTargetTheReservation() {
		var fixture = fixture();
		fixture.server
				.expect(once(),
						requestTo("http://clients/internal/v1/client-lifecycle-reservations/" + RESERVATION_ID
								+ "/commit"))
				.andExpect(method(HttpMethod.POST)).andExpect(headerDoesNotExist("Authorization"))
				.andRespond(withSuccess());
		fixture.server
				.expect(once(),
						requestTo("http://clients/internal/v1/client-lifecycle-reservations/" + RESERVATION_ID
								+ "/release"))
				.andExpect(method(HttpMethod.POST)).andExpect(headerDoesNotExist("Authorization"))
				.andExpect(content().json("""
						{"reason":"ACCOUNT_PERSISTENCE_FAILED"}
						""")).andRespond(withSuccess());

		fixture.adapter.commitReservation(RESERVATION_ID, "corr");
		fixture.adapter.releaseReservation(RESERVATION_ID, "ACCOUNT_PERSISTENCE_FAILED", "corr");

		fixture.server.verify();
	}

	@Test
	void accessDecisionAllowsOrHidesTheClientAsNotFound() {
		var fixture = fixture();
		fixture.server.expect(once(), requestTo("http://clients/internal/v1/client-access-decisions"))
				.andExpect(headerDoesNotExist("Authorization")).andExpect(content().json("""
						{"clientId":"%s","requestingActorId":"%s","legalEntityId":"SG","action":"DELETE_ACCOUNT"}
						""".formatted(CLIENT_ID, USER_ID))).andRespond(withSuccess("""
						{"allowed":true,"reason":null,"checkedAt":"2026-09-20T10:00:01Z"}
						""", MediaType.APPLICATION_JSON));
		fixture.server.expect(once(), requestTo("http://clients/internal/v1/client-access-decisions"))
				.andRespond(withSuccess("""
						{"allowed":false,"reason":"NOT_OWNER","checkedAt":"2026-09-20T10:00:01Z"}
						""", MediaType.APPLICATION_JSON));

		fixture.adapter.authorize(CLIENT_ID, actor(), ClientAction.DELETE_ACCOUNT, "corr");
		var denied = assertThrows(AccountException.class,
				() -> fixture.adapter.authorize(CLIENT_ID, actor(), ClientAction.READ_ACCOUNTS, "corr"));

		assertEquals("client-not-found", denied.code());
		fixture.server.verify();
	}

	@Test
	void clientProblemResponsesSurfaceForTheStableErrorMapping() {
		var fixture = fixture();
		fixture.server.expect(once(), requestTo("http://clients/internal/v1/client-lifecycle-reservations"))
				.andRespond(withStatus(HttpStatus.CONFLICT));

		assertThrows(HttpClientErrorException.Conflict.class,
				() -> fixture.adapter.acquireReservation(CLIENT_ID, actor(), "op-2", "corr"));
	}

	private static AuthorizedActor actor() {
		return new AuthorizedActor(USER_ID, "AGENT", "ACTIVE", new RequestActor("sub", "family",
				Instant.parse("2026-09-20T10:00:00Z"), "SG", "human-secret-token", true));
	}

	private static Fixture fixture() {
		var builder = RestClient.builder().baseUrl("http://clients");
		var server = MockRestServiceServer.bindTo(builder).build();
		return new Fixture(new ClientServiceAdapter(builder.build()), server);
	}

	private record Fixture(ClientServiceAdapter adapter, MockRestServiceServer server) {
	}
}
