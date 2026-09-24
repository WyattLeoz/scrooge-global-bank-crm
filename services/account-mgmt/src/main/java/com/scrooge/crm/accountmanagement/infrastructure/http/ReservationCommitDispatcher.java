package com.scrooge.crm.accountmanagement.infrastructure.http;

import com.scrooge.crm.accountmanagement.domain.ClientCoordinationPort;
import com.scrooge.crm.accountmanagement.domain.ReservationCommitCommandRepository;
import java.time.Clock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class ReservationCommitDispatcher {
	private final ReservationCommitCommandRepository commands;
	private final ClientCoordinationPort clients;
	private final Clock clock;

	public ReservationCommitDispatcher(ReservationCommitCommandRepository commands, ClientCoordinationPort clients,
			Clock clock) {
		this.commands = commands;
		this.clients = clients;
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "${crm.integration.reservation-commit-delay:PT1S}")
	@Transactional
	public void dispatch() {
		for (var command : commands.findTop50ByCompletedAtIsNullOrderByCreatedAtAsc()) {
			try {
				command.attempted();
				clients.commitReservation(command.reservationId(), command.correlationId());
				command.completed(clock.instant());
			} catch (RuntimeException ignored) {
				// The durable command remains pending and is retried idempotently.
			}
		}
	}
}
