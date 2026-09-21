package com.scrooge.crm.accountmanagement.infrastructure.audit;

import com.scrooge.crm.accountmanagement.domain.AuditDeliveryOutcome;
import com.scrooge.crm.accountmanagement.domain.AuditDeliveryStatus;
import com.scrooge.crm.accountmanagement.domain.AuditOutboxRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Low-cardinality delivery signals; no event, actor, client, or account
 * identifier is tagged.
 */
@Component
public class AuditDeliveryMetrics {
	private final MeterRegistry meters;

	public AuditDeliveryMetrics(MeterRegistry meters, AuditOutboxRepository events) {
		this.meters = meters;
		for (var status : new AuditDeliveryStatus[]{AuditDeliveryStatus.PENDING, AuditDeliveryStatus.FAILED}) {
			Gauge.builder("crm.audit.delivery.backlog", events, repository -> repository.countByDeliveryStatus(status))
					.tag("status", status.name()).register(meters);
		}
	}

	void record(AuditDeliveryOutcome outcome) {
		meters.counter("crm.audit.delivery.attempts", "outcome", outcome.name()).increment();
	}

	void terminalFailure(String category) {
		meters.counter("crm.audit.delivery.terminal", "category", category).increment();
	}
}
