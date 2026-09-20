package com.scrooge.crm.accountmanagement.infrastructure.audit;

import com.scrooge.crm.accountmanagement.domain.AuditDeliveryPort;
import com.scrooge.crm.accountmanagement.domain.AuditOutboxRepository;
import java.time.Clock;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@EnableScheduling
public class AuditOutboxDispatcher {
	private final AuditOutboxRepository events;
	private final AuditDeliveryPort sink;
	private final Clock clock;

	public AuditOutboxDispatcher(AuditOutboxRepository events, AuditDeliveryPort sink, Clock clock) {
		this.events = events;
		this.sink = sink;
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "${crm.audit.delivery-delay:PT5S}")
	@Transactional
	public void deliver() {
		for (var event : events.findTop50ByDeliveredAtIsNullOrderByOccurredAtAsc()) {
			try {
				event.attempted();
				sink.deliver(event);
				event.delivered(clock.instant());
			} catch (RuntimeException ignored) {
				// The undelivered event remains eligible for the next scheduled attempt.
			}
		}
	}
}
