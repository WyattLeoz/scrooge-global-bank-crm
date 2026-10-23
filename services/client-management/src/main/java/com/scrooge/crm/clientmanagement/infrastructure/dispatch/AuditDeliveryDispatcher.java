package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.AuditDeliveryOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AuditDeliveryOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.AuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import com.scrooge.crm.clientmanagement.infrastructure.config.AuditDispatchSettings;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Delivers one audit outbox (account, import or transaction-read audit intent) to the User
 * Management-owned shared audit store, independently of the others. Every delivery attempt is
 * counted, so an exhausted event records exactly its configured number of attempts; transient
 * failures back off exponentially from {@code backoffBase}; permanent rejections and exhausted
 * events are retained as {@code FAILED} for operator redrive.
 */
public class AuditDeliveryDispatcher<T extends AuditDeliveryOutbox> {

    private static final Logger log = LoggerFactory.getLogger(AuditDeliveryDispatcher.class);

    private final String name;
    private final AuditDeliveryOutboxRepository<T> outbox;
    private final AuditDeliveryPort<T> auditDelivery;
    private final AuditDispatchSettings settings;
    private final Function<T, String> alertSubject;
    private final Clock clock;
    private final Counter successCounter;
    private final Counter failureCounter;
    private final Counter redriveCounter;

    /**
     * @param name the outbox name in log lines, for example {@code "account audit"}
     * @param metricPrefix the counter prefix, for example {@code "crm.account.audit.dispatch"}
     * @param alertSubject what an alert names after the event ID, for example {@code "Action: X"}
     */
    public AuditDeliveryDispatcher(
        String name,
        String metricPrefix,
        AuditDeliveryOutboxRepository<T> outbox,
        AuditDeliveryPort<T> auditDelivery,
        AuditDispatchSettings settings,
        Function<T, String> alertSubject,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.name = name;
        this.outbox = outbox;
        this.auditDelivery = auditDelivery;
        this.settings = settings;
        this.alertSubject = alertSubject;
        this.clock = clock;
        this.successCounter = meterRegistry.counter(metricPrefix + ".success");
        this.failureCounter = meterRegistry.counter(metricPrefix + ".failure");
        this.redriveCounter = meterRegistry.counter(metricPrefix + ".redrive");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int dispatchPending() {
        Instant now = clock.instant();
        List<T> pending = outbox.findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.PENDING, now);
        int processed = 0;
        for (T event : pending) {
            if (processed >= settings.batchSize()) {
                break;
            }
            processAudit(event, now);
            processed++;
        }
        return processed;
    }

    private void processAudit(T event, Instant now) {
        int nextAttempts = event.attempts() + 1;
        event.attempted();
        try {
            auditDelivery.deliver(event, settings.legalEntityId());
            event.delivered(now);
            outbox.save(event);
            successCounter.increment();
            log.debug("Delivered {} event {}", name, event.eventId());
        } catch (Exception failure) {
            String alert = name.toUpperCase(Locale.ROOT) + " ALERT";
            if (failure instanceof PermanentAuditDeliveryException permanent) {
                event.failed(now, permanent.category());
                outbox.save(event);
                failureCounter.increment();
                log.error("{}: event {} permanently rejected. {}, Category: {}",
                    alert, event.eventId(), alertSubject.apply(event), permanent.category());
            } else if (nextAttempts >= settings.maxDeliveryAttempts()) {
                event.failed(now, "RETRY_EXHAUSTED");
                outbox.save(event);
                failureCounter.increment();
                log.error("{}: event {} exhausted {} attempts. {}",
                    alert, event.eventId(), nextAttempts, alertSubject.apply(event));
            } else {
                Duration backoff = settings.backoffBase().multipliedBy(1L << (nextAttempts - 1));
                event.retryAt(now.plus(backoff), "RETRYABLE_FAILURE");
                outbox.save(event);
                failureCounter.increment();
                log.warn("Transient {} delivery failure for event {}, attempt {} of {}. Retrying at {}",
                    name, event.eventId(), nextAttempts, settings.maxDeliveryAttempts(), event.nextAttemptAt());
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int redriveFailed() {
        Instant now = clock.instant();
        List<T> failed = outbox.findByDeliveryStatusOrderByOccurredAtAsc(AccountAuditDeliveryStatus.FAILED);
        for (T event : failed) {
            event.redrive(now);
            outbox.save(event);
        }
        if (!failed.isEmpty()) {
            redriveCounter.increment(failed.size());
            log.info("Redrove {} failed {} outbox events", failed.size(), name);
        }
        return failed.size();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean redrive(UUID eventId) {
        return outbox.findById(eventId)
            .filter(event -> event.deliveryStatus() == AccountAuditDeliveryStatus.FAILED)
            .map(event -> {
                event.redrive(clock.instant());
                outbox.save(event);
                redriveCounter.increment();
                log.info("Redrove failed {} outbox event {}", name, eventId);
                return true;
            })
            .orElse(false);
    }
}
