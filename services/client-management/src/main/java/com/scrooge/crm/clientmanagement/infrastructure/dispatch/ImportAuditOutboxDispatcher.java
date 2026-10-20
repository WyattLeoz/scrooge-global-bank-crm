package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import com.scrooge.crm.clientmanagement.infrastructure.config.ImportAuditProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Delivers import lifecycle and cursor maintenance audit intent to the User Management-owned shared
 * audit store, independently of transaction-read and account audit delivery. Every delivery attempt
 * is counted, so an exhausted event records exactly its configured number of attempts.
 */
@Service
public class ImportAuditOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(ImportAuditOutboxDispatcher.class);

    private final ImportAuditOutboxRepository importAudits;
    private final ImportAuditDeliveryPort auditDelivery;
    private final ImportAuditProperties properties;
    private final Clock clock;
    private final Counter successCounter;
    private final Counter failureCounter;
    private final Counter redriveCounter;

    public ImportAuditOutboxDispatcher(
        ImportAuditOutboxRepository importAudits,
        ImportAuditDeliveryPort auditDelivery,
        ImportAuditProperties properties,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.importAudits = importAudits;
        this.auditDelivery = auditDelivery;
        this.properties = properties;
        this.clock = clock;
        this.successCounter = meterRegistry.counter("crm.import.audit.dispatch.success");
        this.failureCounter = meterRegistry.counter("crm.import.audit.dispatch.failure");
        this.redriveCounter = meterRegistry.counter("crm.import.audit.dispatch.redrive");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int dispatchPendingImportAuditEvents() {
        Instant now = clock.instant();
        List<ImportAuditOutbox> pending = importAudits
            .findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
                AccountAuditDeliveryStatus.PENDING, now);
        int processed = 0;
        for (ImportAuditOutbox event : pending) {
            if (processed >= properties.batchSize()) {
                break;
            }
            processAudit(event, now);
            processed++;
        }
        return processed;
    }

    private void processAudit(ImportAuditOutbox event, Instant now) {
        int nextAttempts = event.attempts() + 1;
        event.attempted();
        try {
            auditDelivery.deliver(event, properties.legalEntityId());
            event.delivered(now);
            importAudits.save(event);
            successCounter.increment();
            log.debug("Delivered import audit event {}", event.eventId());
        } catch (Exception failure) {
            if (failure instanceof PermanentAuditDeliveryException permanent) {
                event.failed(now, permanent.category());
                importAudits.save(event);
                failureCounter.increment();
                log.error("IMPORT AUDIT ALERT: event {} permanently rejected. Action: {}, Category: {}",
                    event.eventId(), event.action(), permanent.category());
            } else if (nextAttempts >= properties.maxDeliveryAttempts()) {
                event.failed(now, "RETRY_EXHAUSTED");
                importAudits.save(event);
                failureCounter.increment();
                log.error("IMPORT AUDIT ALERT: event {} exhausted {} attempts. Action: {}",
                    event.eventId(), nextAttempts, event.action());
            } else {
                Duration backoff = properties.backoffBase().multipliedBy(1L << (nextAttempts - 1));
                event.retryAt(now.plus(backoff), "RETRYABLE_FAILURE");
                importAudits.save(event);
                failureCounter.increment();
                log.warn("Transient import audit delivery failure for event {}, attempt {} of {}",
                    event.eventId(), nextAttempts, properties.maxDeliveryAttempts());
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int redriveFailedImportAuditEvents() {
        Instant now = clock.instant();
        List<ImportAuditOutbox> failed = importAudits.findByDeliveryStatusOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.FAILED);
        for (ImportAuditOutbox event : failed) {
            event.redrive(now);
            importAudits.save(event);
        }
        if (!failed.isEmpty()) {
            redriveCounter.increment(failed.size());
            log.info("Redrove {} failed import audit outbox events", failed.size());
        }
        return failed.size();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean redriveImportAuditEvent(UUID eventId) {
        return importAudits.findById(eventId)
            .filter(event -> event.deliveryStatus() == AccountAuditDeliveryStatus.FAILED)
            .map(event -> {
                event.redrive(clock.instant());
                importAudits.save(event);
                redriveCounter.increment();
                log.info("Redrove failed import audit outbox event {}", eventId);
                return true;
            })
            .orElse(false);
    }
}
