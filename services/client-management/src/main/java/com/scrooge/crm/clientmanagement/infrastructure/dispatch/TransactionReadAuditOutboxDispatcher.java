package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.infrastructure.config.TransactionReadAuditProperties;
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
 * Delivers transaction read audit intent to the User Management-owned shared audit store. Every
 * delivery attempt is counted, so an exhausted event records exactly its configured number of
 * attempts.
 */
@Service
public class TransactionReadAuditOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(TransactionReadAuditOutboxDispatcher.class);

    private final TransactionReadAuditOutboxRepository readAudits;
    private final TransactionReadAuditDeliveryPort auditDelivery;
    private final TransactionReadAuditProperties properties;
    private final Clock clock;
    private final Counter successCounter;
    private final Counter failureCounter;
    private final Counter redriveCounter;

    public TransactionReadAuditOutboxDispatcher(
        TransactionReadAuditOutboxRepository readAudits,
        TransactionReadAuditDeliveryPort auditDelivery,
        TransactionReadAuditProperties properties,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.readAudits = readAudits;
        this.auditDelivery = auditDelivery;
        this.properties = properties;
        this.clock = clock;
        this.successCounter = meterRegistry.counter("crm.transaction.read-audit.dispatch.success");
        this.failureCounter = meterRegistry.counter("crm.transaction.read-audit.dispatch.failure");
        this.redriveCounter = meterRegistry.counter("crm.transaction.read-audit.dispatch.redrive");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int dispatchPendingTransactionReadAuditEvents() {
        Instant now = clock.instant();
        List<TransactionReadAuditOutbox> pending = readAudits
            .findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
                AccountAuditDeliveryStatus.PENDING, now);
        int processed = 0;
        for (TransactionReadAuditOutbox event : pending) {
            if (processed >= properties.batchSize()) {
                break;
            }
            processAudit(event, now);
            processed++;
        }
        return processed;
    }

    private void processAudit(TransactionReadAuditOutbox event, Instant now) {
        int nextAttempts = event.attempts() + 1;
        event.attempted();
        try {
            auditDelivery.deliver(event, properties.legalEntityId());
            event.delivered(now);
            readAudits.save(event);
            successCounter.increment();
            log.debug("Delivered transaction read audit event {}", event.eventId());
        } catch (Exception failure) {
            if (failure instanceof PermanentAuditDeliveryException permanent) {
                event.failed(now, permanent.category());
                readAudits.save(event);
                failureCounter.increment();
                log.error("TRANSACTION READ AUDIT ALERT: event {} permanently rejected. Action: {}, Category: {}",
                    event.eventId(), event.action(), permanent.category());
            } else if (nextAttempts >= properties.maxDeliveryAttempts()) {
                event.failed(now, "RETRY_EXHAUSTED");
                readAudits.save(event);
                failureCounter.increment();
                log.error("TRANSACTION READ AUDIT ALERT: event {} exhausted {} attempts. Action: {}",
                    event.eventId(), nextAttempts, event.action());
            } else {
                Duration backoff = properties.backoffBase().multipliedBy(1L << (nextAttempts - 1));
                event.retryAt(now.plus(backoff), "RETRYABLE_FAILURE");
                readAudits.save(event);
                failureCounter.increment();
                log.warn("Transient transaction read audit delivery failure for event {}, attempt {} of {}. Retrying at {}",
                    event.eventId(), nextAttempts, properties.maxDeliveryAttempts(), event.nextAttemptAt());
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int redriveFailedTransactionReadAuditEvents() {
        Instant now = clock.instant();
        List<TransactionReadAuditOutbox> failed = readAudits.findByDeliveryStatusOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.FAILED);
        for (TransactionReadAuditOutbox event : failed) {
            event.redrive(now);
            readAudits.save(event);
        }
        if (!failed.isEmpty()) {
            redriveCounter.increment(failed.size());
            log.info("Redrove {} failed transaction read audit outbox events", failed.size());
        }
        return failed.size();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean redriveTransactionReadAuditEvent(UUID eventId) {
        return readAudits.findById(eventId)
            .filter(event -> event.deliveryStatus() == AccountAuditDeliveryStatus.FAILED)
            .map(event -> {
                event.redrive(clock.instant());
                readAudits.save(event);
                redriveCounter.increment();
                log.info("Redrove failed transaction read audit outbox event {}", eventId);
                return true;
            })
            .orElse(false);
    }
}
