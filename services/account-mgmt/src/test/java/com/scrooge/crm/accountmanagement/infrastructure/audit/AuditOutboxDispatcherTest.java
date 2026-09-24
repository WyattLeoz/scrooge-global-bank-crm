package com.scrooge.crm.accountmanagement.infrastructure.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.accountmanagement.domain.AuditDeliveryOutcome;
import com.scrooge.crm.accountmanagement.domain.AuditDeliveryPort;
import com.scrooge.crm.accountmanagement.domain.AuditDeliveryStatus;
import com.scrooge.crm.accountmanagement.domain.AuditOutbox;
import com.scrooge.crm.accountmanagement.domain.AuditOutboxRepository;
import com.scrooge.crm.accountmanagement.infrastructure.config.AuditDeliveryProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class AuditOutboxDispatcherTest {
	private static final Instant NOW = Instant.parse("2026-09-15T04:00:00Z");
	private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
	private static final AuditDeliveryProperties POLICY = new AuditDeliveryProperties(3, Duration.ofSeconds(5),
			Duration.ofMinutes(1));

	@Test
	void retryableFailureUsesBoundedBackoffAndKeepsTheSameEventId() {
		var fixture = fixture();
		UUID eventId = fixture.event.eventId();
		when(fixture.sink.deliver(fixture.event)).thenReturn(AuditDeliveryOutcome.RETRYABLE_FAILURE);

		fixture.dispatcher.deliver();

		assertThat(fixture.event.eventId()).isEqualTo(eventId);
		assertThat(fixture.event.attempts()).isEqualTo(1);
		assertThat(fixture.event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.PENDING);
		assertThat(fixture.event.nextAttemptAt()).isEqualTo(NOW.plusSeconds(5));
		assertThat(fixture.event.lastErrorCategory()).isEqualTo("RETRYABLE_FAILURE");
	}

	@Test
	void acceptedAndIdenticalReplayAreBothDelivered() {
		for (AuditDeliveryOutcome outcome : List.of(AuditDeliveryOutcome.ACCEPTED,
				AuditDeliveryOutcome.ALREADY_PRESENT)) {
			var fixture = fixture();
			when(fixture.sink.deliver(fixture.event)).thenReturn(outcome);

			fixture.dispatcher.deliver();

			assertThat(fixture.event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.DELIVERED);
			assertThat(fixture.event.deliveredAt()).isEqualTo(NOW);
		}
	}

	@Test
	void conflictAndPermanentRejectionFailWithoutRetry() {
		for (AuditDeliveryOutcome outcome : List.of(AuditDeliveryOutcome.INTEGRITY_CONFLICT,
				AuditDeliveryOutcome.PERMANENT_FAILURE)) {
			var fixture = fixture();
			when(fixture.sink.deliver(fixture.event)).thenReturn(outcome);

			fixture.dispatcher.deliver();

			assertThat(fixture.event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.FAILED);
			assertThat(fixture.event.attempts()).isEqualTo(1);
			assertThat(fixture.event.failedAt()).isEqualTo(NOW);
		}
	}

	@Test
	void thirdRetryableFailureIsRetainedAsFailedAndCanBeRedriven() {
		var fixture = fixture();
		when(fixture.sink.deliver(fixture.event)).thenReturn(AuditDeliveryOutcome.RETRYABLE_FAILURE);

		fixture.dispatcher.deliver();
		fixture.dispatcher.deliver();
		fixture.dispatcher.deliver();

		verify(fixture.sink, times(3)).deliver(fixture.event);
		assertThat(fixture.event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.FAILED);
		assertThat(fixture.event.lastErrorCategory()).isEqualTo("RETRY_EXHAUSTED");

		fixture.event.redrive(NOW.plusSeconds(30));
		assertThat(fixture.event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.PENDING);
		assertThat(fixture.event.attempts()).isZero();
		assertThat(fixture.event.redriveCount()).isEqualTo(1);
		assertThat(fixture.event.nextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
	}

	@Test
	void redrivenEventIsDeliveredOnTheNextPoll() {
		var fixture = fixture();
		when(fixture.sink.deliver(fixture.event)).thenReturn(AuditDeliveryOutcome.RETRYABLE_FAILURE,
				AuditDeliveryOutcome.RETRYABLE_FAILURE, AuditDeliveryOutcome.RETRYABLE_FAILURE,
				AuditDeliveryOutcome.ACCEPTED);
		fixture.dispatcher.deliver();
		fixture.dispatcher.deliver();
		fixture.dispatcher.deliver();

		fixture.event.redrive(NOW);
		fixture.dispatcher.deliver();

		assertThat(fixture.event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.DELIVERED);
		assertThat(fixture.event.attempts()).isEqualTo(1);
		assertThat(fixture.event.redriveCount()).isEqualTo(1);
	}

	@Test
	void recordsLowCardinalityOutcomeTerminalAndBacklogMetrics() {
		var fixture = fixture();
		when(fixture.sink.deliver(fixture.event)).thenReturn(AuditDeliveryOutcome.INTEGRITY_CONFLICT);
		when(fixture.events.countByDeliveryStatus(AuditDeliveryStatus.FAILED)).thenReturn(1L);

		fixture.dispatcher.deliver();

		assertThat(fixture.meters.counter("crm.audit.delivery.attempts", "outcome", "INTEGRITY_CONFLICT").count())
				.isEqualTo(1);
		assertThat(fixture.meters.counter("crm.audit.delivery.terminal", "category", "INTEGRITY_CONFLICT").count())
				.isEqualTo(1);
		assertThat(fixture.meters.get("crm.audit.delivery.backlog").tag("status", "FAILED").gauge().value())
				.isEqualTo(1);
		assertThat(fixture.meters.get("crm.audit.delivery.backlog").tag("status", "PENDING").gauge().value()).isZero();
	}

	@Test
	void thrownDependencyFailureIsClassifiedAsRetryable() {
		var fixture = fixture();
		when(fixture.sink.deliver(fixture.event)).thenThrow(new RuntimeException("connection reset"));

		fixture.dispatcher.deliver();

		assertThat(fixture.event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.PENDING);
		assertThat(fixture.event.lastErrorCategory()).isEqualTo("RETRYABLE_FAILURE");
	}

	private static Fixture fixture() {
		var events = mock(AuditOutboxRepository.class);
		var sink = mock(AuditDeliveryPort.class);
		var event = new AuditOutbox(UUID.randomUUID(), "operation", "correlation", "actor", UUID.randomUUID(),
				UUID.randomUUID(), "ACCOUNT_CREATED", "SUCCEEDED", NOW);
		when(events.findTop50ByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
				AuditDeliveryStatus.PENDING, NOW)).thenReturn(List.of(event));
		var meters = new SimpleMeterRegistry();
		var metrics = new AuditDeliveryMetrics(meters, events);
		return new Fixture(event, events, sink, meters,
				new AuditOutboxDispatcher(events, sink, CLOCK, POLICY, metrics));
	}

	private record Fixture(AuditOutbox event, AuditOutboxRepository events, AuditDeliveryPort sink,
			SimpleMeterRegistry meters, AuditOutboxDispatcher dispatcher) {
	}
}
