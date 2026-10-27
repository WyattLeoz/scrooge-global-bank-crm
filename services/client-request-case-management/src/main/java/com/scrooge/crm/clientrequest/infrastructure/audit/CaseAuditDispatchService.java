package com.scrooge.crm.clientrequest.infrastructure.audit;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CaseAuditDispatchService {

    private final AuditOutboxRepository outbox;
    private final Clock clock;

    public CaseAuditDispatchService(AuditOutboxRepository outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<AuditOutbox> pending() {
        return outbox.findByStatusAndAvailableAtLessThanEqualOrderByOccurredAtAsc(
                "PENDING", clock.instant(), PageRequest.of(0, 100));
    }

    @Transactional
    public void delivered(UUID eventId) {
        outbox.findById(eventId).ifPresent(event -> event.delivered(clock.instant()));
    }

    @Transactional
    public void retry(UUID eventId, RuntimeException failure) {
        outbox.findById(eventId).ifPresent(event -> event.retry(clock.instant(), failure.getClass().getSimpleName()));
    }

    @Transactional
    public void retry(UUID eventId) {
        outbox.findById(eventId).ifPresent(event -> event.retry(clock.instant(), "EVENTBRIDGE_REJECTED"));
    }
}
