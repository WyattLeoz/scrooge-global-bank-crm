package com.scrooge.crm.usermanagement.domain.notification;

import com.scrooge.crm.usermanagement.domain.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Short transactions that own notification claims; no provider call occurs here. */
@Service
public class NotificationClaimService {
    private static final int BATCH_SIZE = 10;
    private static final Duration STALE_AFTER = Duration.ofMinutes(2);
    private static final Duration INITIAL_RETRY_AFTER = Duration.ofSeconds(30);
    private static final Duration MAX_RETRY_AFTER = Duration.ofMinutes(15);
    private final NotificationOutboxRepository outbox;
    private final Clock clock;

    public NotificationClaimService(NotificationOutboxRepository outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    public List<NotificationOutbox> claimBatch(String claimToken) {
        Instant now = now();
        List<NotificationOutbox> rows = outbox.lockDispatchableBatch(now, BATCH_SIZE);
        rows.forEach(row -> row.claim(claimToken, now));
        return rows;
    }

    @Transactional
    public void recoverStaleClaims() {
        Instant now = now();
        outbox.lockStaleClaims(now.minus(STALE_AFTER), BATCH_SIZE)
                .forEach(row -> row.retryAt(now.plus(INITIAL_RETRY_AFTER), "DISPATCHER_CLAIM_EXPIRED"));
    }

    @Transactional
    public void settle(UUID id, String claimToken, NotificationResult result) {
        Optional<NotificationOutbox> owned = outbox.findByIdForUpdate(id)
                .filter(row -> row.status() == NotificationStatus.CLAIMED && claimToken.equals(row.claimedBy()));
        if (owned.isEmpty()) {
            return;
        }
        NotificationOutbox row = owned.get();
        Instant now = now();
        switch (result.outcome()) {
            case DELIVERED -> row.deliver(now);
            case TRANSIENT -> row.retryAt(now.plus(retryDelay(row.attemptCount())), result.code());
            case REJECTED -> row.fail(result.code(), now);
        }
    }

    @Transactional
    public void supersede(UUID id, String claimToken, String code) {
        outbox.findByIdForUpdate(id)
                .filter(row -> row.status() == NotificationStatus.CLAIMED && claimToken.equals(row.claimedBy()))
                .ifPresent(row -> row.supersede(code, now()));
    }

    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }

    /** 30 s, 60 s, 120 s … capped at fifteen minutes; claim count includes this failed attempt. */
    private static Duration retryDelay(int attemptCount) {
        int shifts = Math.min(Math.max(attemptCount - 1, 0), 10);
        Duration candidate = INITIAL_RETRY_AFTER.multipliedBy(1L << shifts);
        return candidate.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER : candidate;
    }
}
