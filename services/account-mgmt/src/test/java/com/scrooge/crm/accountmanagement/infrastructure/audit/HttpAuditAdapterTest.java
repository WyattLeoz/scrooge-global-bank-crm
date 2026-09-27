package com.scrooge.crm.accountmanagement.infrastructure.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.scrooge.crm.accountmanagement.domain.AuditDeliveryOutcome;
import com.scrooge.crm.accountmanagement.domain.AuditOutbox;
import java.time.Instant;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

class HttpAuditAdapterTest {
	private static final UUID EVENT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
	private static final UUID CLIENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
	private static final UUID ACCOUNT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
	private static final Instant OCCURRED_AT = Instant.parse("2026-09-21T00:00:00Z");

	@Test
	void sendsTheExactCanonicalAccountEnvelopeToUserManagement() throws IOException {
		var fixture = fixture();
		fixture.server.expect(requestTo("https://user.test/internal/v1/audit-events"))
				.andExpect(method(HttpMethod.POST))
				.andExpect(content().json(
						Files.readString(Path.of("src/test/resources/contracts/audit/account-created.json")), true))
				.andRespond(withStatus(HttpStatus.CREATED));

		assertThat(fixture.adapter.deliver(event())).isEqualTo(AuditDeliveryOutcome.ACCEPTED);
		fixture.server.verify();
	}

	@Test
	void requestsTheDedicatedAuditWriteRegistration() {
		var fixture = fixture();
		fixture.server.expect(requestTo("https://user.test/internal/v1/audit-events"))
				.andRespond(withStatus(HttpStatus.CREATED));

		fixture.adapter.deliver(event());

		assertThat(fixture.registrationIds).containsExactly("user-management-audit");
	}

	@Test
	void propagatesTransportFailuresForTheDispatcherToRetry() {
		var fixture = fixture();
		fixture.server.expect(requestTo("https://user.test/internal/v1/audit-events")).andRespond(request -> {
			throw new IOException("connection reset");
		});

		assertThatThrownBy(() -> fixture.adapter.deliver(event())).isInstanceOf(ResourceAccessException.class);
	}

	@ParameterizedTest
	@MethodSource("responses")
	void classifiesOwnerResponses(int status, AuditDeliveryOutcome expected) {
		var fixture = fixture();
		fixture.server.expect(requestTo("https://user.test/internal/v1/audit-events"))
				.andRespond(withStatus(HttpStatus.valueOf(status)));

		assertThat(fixture.adapter.deliver(event())).isEqualTo(expected);
		fixture.server.verify();
	}

	private static Stream<Arguments> responses() {
		return Stream.of(Arguments.of(200, AuditDeliveryOutcome.ALREADY_PRESENT),
				Arguments.of(201, AuditDeliveryOutcome.ACCEPTED),
				Arguments.of(400, AuditDeliveryOutcome.PERMANENT_FAILURE),
				Arguments.of(401, AuditDeliveryOutcome.PERMANENT_FAILURE),
				Arguments.of(403, AuditDeliveryOutcome.PERMANENT_FAILURE),
				Arguments.of(409, AuditDeliveryOutcome.INTEGRITY_CONFLICT),
				Arguments.of(429, AuditDeliveryOutcome.RETRYABLE_FAILURE),
				Arguments.of(500, AuditDeliveryOutcome.RETRYABLE_FAILURE),
				Arguments.of(503, AuditDeliveryOutcome.RETRYABLE_FAILURE));
	}

	private static Fixture fixture() {
		List<String> registrationIds = new CopyOnWriteArrayList<>();
		var resolver = new RequestAttributeClientRegistrationIdResolver();
		RestClient.Builder builder = RestClient.builder().baseUrl("https://user.test")
				.requestInterceptor((request, body, execution) -> {
					registrationIds.add(resolver.resolve(request));
					return execution.execute(request, body);
				});
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		return new Fixture(new HttpAuditAdapter(builder.build(), "SG"), server, registrationIds);
	}

	private static AuditOutbox event() {
		return new AuditOutbox(EVENT_ID, "operation-1", "correlation-1", "44444444-4444-4444-8444-444444444444",
				CLIENT_ID, ACCOUNT_ID, "ACCOUNT_CREATED", "SUCCEEDED", OCCURRED_AT);
	}

	private record Fixture(HttpAuditAdapter adapter, MockRestServiceServer server, List<String> registrationIds) {
	}
}
