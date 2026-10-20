package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditDeliveryStatus;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import com.scrooge.crm.clientmanagement.infrastructure.config.AccountAuditProperties;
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
 * Delivers consolidated account audit intent to the User Management-owned shared audit store.
 * Every delivery attempt is counted, so an exhausted event records exactly its configured number of
 * attempts.
 */
@Service
public class AccountAuditOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(AccountAuditOutboxDispatcher.class);

    private final AccountAuditOutboxRepository accountAudits;
    private final AccountAuditDeliveryPort auditDelivery;
    private final AccountAuditProperties properties;
    private final Clock clock;
    private final Counter successCounter;
    private final Counter failureCounter;
    private final Counter redriveCounter;

    public AccountAuditOutboxDispatcher(
        AccountAuditOutboxRepository accountAudits,
        AccountAuditDeliveryPort auditDelivery,
        AccountAuditProperties properties,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.accountAudits = accountAudits;
        this.auditDelivery = auditDelivery;
        this.properties = properties;
        this.clock = clock;
        this.successCounter = meterRegistry.counter("crm.account.audit.dispatch.success");
        this.failureCounter = meterRegistry.counter("crm.account.audit.dispatch.failure");
        this.redriveCounter = meterRegistry.counter("crm.account.audit.dispatch.redrive");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int dispatchPendingAccountAuditEvents() {
        Instant now = clock.instant();
        List<AccountAuditOutbox> pending = accountAudits
            .findByDeliveryStatusAndNextAttemptAtLessThanEqualOrderByOccurredAtAsc(
                AccountAuditDeliveryStatus.PENDING, now);
        int processed = 0;
        for (AccountAuditOutbox event : pending) {
            if (processed >= properties.batchSize()) {
                break;
            }
            processAudit(event, now);
            processed++;
        }
        return processed;
    }

    private void processAudit(AccountAuditOutbox event, Instant now) {
        int nextAttempts = event.attempts() + 1;
        event.attempted();
        try {
            auditDelivery.deliver(event, properties.legalEntityId());
            event.delivered(now);
            accountAudits.save(event);
            successCounter.increment();
            log.debug("Delivered account audit event {}", event.eventId());
        } catch (Exception failure) {
            if (failure instanceof PermanentAuditDeliveryException permanent) {
                event.failed(now, permanent.category());
                accountAudits.save(event);
                failureCounter.increment();
                log.error("ACCOUNT AUDIT ALERT: event {} permanently rejected. Action: {}, Account: {}, Category: {}",
                    event.eventId(), event.action(), event.accountId(), permanent.category());
            } else if (nextAttempts >= properties.maxDeliveryAttempts()) {
                event.failed(now, "RETRY_EXHAUSTED");
                accountAudits.save(event);
                failureCounter.increment();
                log.error("ACCOUNT AUDIT ALERT: event {} exhausted {} attempts. Action: {}, Account: {}",
                    event.eventId(), nextAttempts, event.action(), event.accountId());
            } else {
                Duration backoff = properties.backoffBase().multipliedBy(1L << (nextAttempts - 1));
                event.retryAt(now.plus(backoff), "RETRYABLE_FAILURE");
                accountAudits.save(event);
                failureCounter.increment();
                log.warn("Transient account audit delivery failure for event {}, attempt {} of {}. Retrying at {}",
                    event.eventId(), nextAttempts, properties.maxDeliveryAttempts(), event.nextAttemptAt());
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int redriveFailedAccountAuditEvents() {
        Instant now = clock.instant();
        List<AccountAuditOutbox> failed = accountAudits.findByDeliveryStatusOrderByOccurredAtAsc(
            AccountAuditDeliveryStatus.FAILED);
        for (AccountAuditOutbox event : failed) {
            event.redrive(now);
            accountAudits.save(event);
        }
        if (!failed.isEmpty()) {
            redriveCounter.increment(failed.size());
            log.info("Redrove {} failed account audit outbox events", failed.size());
        }
        return failed.size();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean redriveAccountAuditEvent(UUID eventId) {
        return accountAudits.findById(eventId)
            .filter(event -> event.deliveryStatus() == AccountAuditDeliveryStatus.FAILED)
            .map(event -> {
                event.redrive(clock.instant());
                accountAudits.save(event);
                redriveCounter.increment();
                log.info("Redrove failed account audit outbox event {}", eventId);
                return true;
            })
            .orElse(false);
    }
}
