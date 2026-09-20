package com.scrooge.crm.accountmanagement.infrastructure.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.accountmanagement.domain.AuditDeliveryPort;
import com.scrooge.crm.accountmanagement.domain.AuditOutbox;
import com.scrooge.crm.accountmanagement.domain.AuditOutboxRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditOutboxDispatcherTest {
	@Test
	void failedDeliveryRemainsEligibleForRetryWithTheSameEventId() {
		var events = mock(AuditOutboxRepository.class);
		var sink = mock(AuditDeliveryPort.class);
		var clock = Clock.fixed(Instant.parse("2026-09-15T04:00:00Z"), ZoneOffset.UTC);
		var event = new AuditOutbox(UUID.randomUUID(), "operation", "correlation", "actor", UUID.randomUUID(),
				UUID.randomUUID(), "ACCOUNT_CREATED", "SUCCESS", clock.instant());
		var eventId = event.eventId();
		when(events.findTop50ByDeliveredAtIsNullOrderByOccurredAtAsc()).thenReturn(List.of(event));
		doThrow(new RuntimeException("audit unavailable")).doNothing().when(sink).deliver(event);

		var dispatcher = new AuditOutboxDispatcher(events, sink, clock);
		dispatcher.deliver();
		dispatcher.deliver();

		verify(sink, times(2)).deliver(event);
		assertEquals(2, event.attempts());
		assertEquals(eventId, event.eventId());
		assertEquals(clock.instant(), event.deliveredAt());
	}
}
