package com.scrooge.crm.usermanagement.domain;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditDenialReason;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import com.scrooge.crm.usermanagement.domain.audit.AuditRedriveService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;
import com.scrooge.crm.usermanagement.domain.audit.AuditSourceService;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Comparator;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

/**
 * A fake final audit store for tests that exercise delivery without AWS.
 *
 * <p><b>Not evidence of DynamoDB behaviour.</b> It follows the {@link AuditPort} contract -
 * accept the first event, report an identical retry as already present, refuse different
 * content under an existing ID - but a test passing against it says nothing about the real
 * conditional write. That evidence comes from {@code DynamoDbAuditAdapterIT} against an
 * emulator, and from deployed-AWS checks after that.
 */
public class InMemoryAuditPort implements AuditPort, AuditReadPort {

    private final Map<UUID, AuditEvent> stored = new ConcurrentHashMap<>();
    private final AtomicInteger deliveryAttempts = new AtomicInteger();
    private volatile boolean unavailable;

    @Override
    public AuditDeliveryOutcome deliver(AuditEvent event) {
        deliveryAttempts.incrementAndGet();
        if (unavailable) {
            return AuditDeliveryOutcome.UNAVAILABLE;
        }
        AuditEvent existing = stored.putIfAbsent(event.eventId(), event);
        if (existing == null) {
            return AuditDeliveryOutcome.ACCEPTED;
        }
        return existing.contentDigest().equals(event.contentDigest())
                ? AuditDeliveryOutcome.ALREADY_PRESENT
                : AuditDeliveryOutcome.CONFLICTED;
    }

    /** Every later delivery reports {@link AuditDeliveryOutcome#UNAVAILABLE} until restored. */
    public void makeUnavailable() {
        unavailable = true;
    }

    public void makeAvailable() {
        unavailable = false;
    }

    /** Forgets every stored event and attempt and restores availability, for a shared bean. */
    public void clear() {
        stored.clear();
        deliveryAttempts.set(0);
        unavailable = false;
    }

    public Optional<AuditEvent> storedEvent(UUID eventId) {
        return Optional.ofNullable(stored.get(eventId));
    }

    public int storedCount() {
        return stored.size();
    }

    /** Calls to {@link #deliver}, including those that reported a failure. */
    public int deliveryAttempts() {
        return deliveryAttempts.get();
    }

    @Override
    public Page<AuditReadRecord> list(Pageable pageable) {
        List<AuditEvent> ordered = stored.values().stream()
                .sorted(Comparator.comparing(AuditEvent::occurredAt).reversed()
                        .thenComparing(AuditEvent::eventId, Comparator.reverseOrder()))
                .toList();
        int start = (int) Math.min(pageable.getOffset(), ordered.size());
        int end = Math.min(start + pageable.getPageSize(), ordered.size());
        return new PageImpl<>(ordered.subList(start, end).stream().map(this::readRecord).toList(), pageable, ordered.size());
    }

    @Override
    public Optional<AuditReadRecord> findById(UUID eventId) {
        return storedEvent(eventId).map(this::readRecord);
    }

    @Override
    public Page<AuditReadRecord> listClient(UUID clientId, String legalEntityId, Pageable pageable) {
        return new PageImpl<>(List.of(), pageable, 0);
    }

    private AuditReadRecord readRecord(AuditEvent event) {
        return new AuditReadRecord(event.eventId(), AuditSourceService.USER_MANAGEMENT, "test-legal-entity",
                event.actorUserId() == null ? "SYSTEM" : event.actorUserId().toString(), event.targetUserId(),
                null, null, event.action().name(), event.outcome(), null, event.occurredAt(),
                event.correlationId().value());
    }
}
