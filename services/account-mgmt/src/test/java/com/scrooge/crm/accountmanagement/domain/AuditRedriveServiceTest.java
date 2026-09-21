package com.scrooge.crm.accountmanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditRedriveServiceTest {
	private static final Instant NOW = Instant.parse("2026-09-21T01:00:00Z");
	private final AuditOutboxRepository events = mock(AuditOutboxRepository.class);
	private final AuditRedriveService service = new AuditRedriveService(events, Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void redrivesARetainedFailedEventForImmediateDelivery() {
		var event = event();
		event.attempted();
		event.failed(NOW.minusSeconds(60), "RETRY_EXHAUSTED");
		when(events.findById(event.eventId())).thenReturn(Optional.of(event));

		service.redrive(event.eventId());

		assertThat(event.deliveryStatus()).isEqualTo(AuditDeliveryStatus.PENDING);
		assertThat(event.nextAttemptAt()).isEqualTo(NOW);
		assertThat(event.redriveCount()).isEqualTo(1);
	}

	@Test
	void rejectsAnUnknownEvent() {
		var eventId = UUID.randomUUID();
		when(events.findById(eventId)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.redrive(eventId)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void rejectsAnEventThatHasNotFailed() {
		var event = event();
		when(events.findById(event.eventId())).thenReturn(Optional.of(event));

		assertThatThrownBy(() -> service.redrive(event.eventId())).isInstanceOf(IllegalStateException.class);
		assertThat(event.redriveCount()).isZero();
	}

	private static AuditOutbox event() {
		return new AuditOutbox(UUID.randomUUID(), "operation", "correlation", UUID.randomUUID().toString(),
				UUID.randomUUID(), UUID.randomUUID(), "ACCOUNT_DELETED", "SUCCEEDED", NOW.minusSeconds(120));
	}
}
