package com.scrooge.crm.accountmanagement.domain;

import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Returns a retained FAILED audit event to the pending queue for another full
 * attempt cycle.
 */
@Service
public class AuditRedriveService {
	private static final Logger log = LoggerFactory.getLogger(AuditRedriveService.class);
	private final AuditOutboxRepository events;
	private final Clock clock;

	public AuditRedriveService(AuditOutboxRepository events, Clock clock) {
		this.events = events;
		this.clock = clock;
	}

	@Transactional
	public void redrive(UUID eventId) {
		AuditOutbox event = events.findById(eventId)
				.orElseThrow(() -> new IllegalArgumentException("audit event not found"));
		String previousCategory = event.lastErrorCategory();
		event.redrive(clock.instant());
		log.info("Audit event redriven eventId={} previousCategory={} redriveCount={}", eventId, previousCategory,
				event.redriveCount());
	}
}
