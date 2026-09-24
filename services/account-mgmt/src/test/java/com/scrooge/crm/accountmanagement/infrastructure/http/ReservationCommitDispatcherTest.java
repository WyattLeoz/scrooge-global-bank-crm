package com.scrooge.crm.accountmanagement.infrastructure.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.accountmanagement.domain.ClientCoordinationPort;
import com.scrooge.crm.accountmanagement.domain.ReservationCommitCommand;
import com.scrooge.crm.accountmanagement.domain.ReservationCommitCommandRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReservationCommitDispatcherTest {
	private final ReservationCommitCommandRepository commands = mock(ReservationCommitCommandRepository.class);
	private final ClientCoordinationPort clients = mock(ClientCoordinationPort.class);
	private final Clock clock = Clock.fixed(Instant.parse("2026-09-20T12:00:00Z"), ZoneOffset.UTC);
	private final ReservationCommitDispatcher dispatcher = new ReservationCommitDispatcher(commands, clients, clock);

	@Test
	void marksSuccessfulCommitComplete() {
		var command = command();
		when(commands.findTop50ByCompletedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of(command));

		dispatcher.dispatch();

		verify(clients).commitReservation(command.reservationId(), "corr");
		assertNotNull(command.completedAt());
		assertEquals(1, command.attempts());
	}

	@Test
	void leavesFailedCommitPendingForRetry() {
		var command = command();
		when(commands.findTop50ByCompletedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of(command));
		doThrow(new IllegalStateException("timeout")).when(clients).commitReservation(command.reservationId(), "corr");

		dispatcher.dispatch();

		assertNull(command.completedAt());
		assertEquals(1, command.attempts());
	}

	private ReservationCommitCommand command() {
		return new ReservationCommitCommand(UUID.randomUUID(), UUID.randomUUID(), "corr", clock.instant());
	}
}
