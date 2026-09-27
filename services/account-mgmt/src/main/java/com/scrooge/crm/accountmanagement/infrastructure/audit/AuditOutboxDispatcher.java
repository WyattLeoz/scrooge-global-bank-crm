package com.scrooge.crm.accountmanagement.infrastructure.audit;

import com.scrooge.crm.accountmanagement.domain.AuditDeliveryPort;
import com.scrooge.crm.accountmanagement.domain.AuditDeliveryOutcome;
import com.scrooge.crm.accountmanagement.domain.AuditDeliveryStatus;
import com.scrooge.crm.accountmanagement.domain.AuditOutbox;
import com.scrooge.crm.accountmanagement.domain.AuditOutboxRepository;
import com.scrooge.crm.accountmanagement.infrastructure.config.AuditDeliveryProperties;
import java.time.Clock;
import java.time.Instant;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@EnableScheduling
public class AuditOutboxDispatcher {
	private static final Logger log = LoggerFactory.getLogger(AuditOutboxDispatcher.class);
	private final AuditOutboxRepository events;
	private final AuditDeliveryPort sink;
	private final Clock clock;
	private final AuditDeliveryProperties policy;
	private final AuditDeliveryMetrics metrics;

	public AuditOutboxDispatcher(AuditOutboxRepository events, AuditDeliveryPort sink, Clock clock,
			AuditDeliveryProperties policy, AuditDeliveryMetrics metrics) {
		this.events = events;
		this.sink = sink;
		this.clock = clock;
		this.policy = policy;
		this.metrics = metrics;
	}

	@Scheduled(fixedDelayString = "${crm.account.audit.delivery-delay:PT5S}")
	@Transactional
	public void deliver() {
		var now = clock.instant();
		for (var event : events.findTop50ByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
				AuditDeliveryStatus.PENDING, now)) {
			AuditDeliveryOutcome outcome;
			try {
				event.attempted();
				outcome = sink.deliver(event);
			} catch (RuntimeException ignored) {
				outcome = AuditDeliveryOutcome.RETRYABLE_FAILURE;
			}
			metrics.record(outcome);
			settle(event, outcome, now);
		}
	}

	private void settle(AuditOutbox event, AuditDeliveryOutcome outcome, Instant now) {
		if (outcome.delivered()) {
			event.delivered(now);
			return;
		}
		if (outcome == AuditDeliveryOutcome.INTEGRITY_CONFLICT) {
			event.failed(now, "INTEGRITY_CONFLICT");
			metrics.terminalFailure("INTEGRITY_CONFLICT");
			log.error("Audit delivery integrity conflict eventId={} action={}; event retained", event.eventId(),
					event.action());
			return;
		}
		if (outcome == AuditDeliveryOutcome.PERMANENT_FAILURE) {
			event.failed(now, "PERMANENT_REJECTION");
			metrics.terminalFailure("PERMANENT_REJECTION");
			log.error("Audit delivery permanently rejected eventId={} action={}; event retained", event.eventId(),
					event.action());
			return;
		}
		if (event.attempts() >= policy.maxAttempts()) {
			event.failed(now, "RETRY_EXHAUSTED");
			metrics.terminalFailure("RETRY_EXHAUSTED");
			log.error("Audit delivery attempts exhausted eventId={} action={}; event retained", event.eventId(),
					event.action());
			return;
		}
		event.retryAt(now.plus(policy.delayAfter(event.attempts())), "RETRYABLE_FAILURE");
		log.warn("Audit delivery will retry eventId={} action={} attempt={}", event.eventId(), event.action(),
				event.attempts());
	}
}
