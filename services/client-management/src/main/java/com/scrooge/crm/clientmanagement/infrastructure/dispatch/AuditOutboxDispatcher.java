package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStorePort;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import com.scrooge.crm.clientmanagement.infrastructure.config.AuditDispatcherProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(AuditOutboxDispatcher.class);

    private final JdbcTemplate jdbc;
    private final AuditStorePort auditStore;
    private final AuditDispatcherProperties properties;
    private final Clock clock;
    private final Counter successCounter;
    private final Counter failureCounter;
    private final Counter permanentFailureCounter;
    private final Counter redriveCounter;
    private final MeterRegistry meterRegistry;

    public AuditOutboxDispatcher(
        JdbcTemplate jdbc,
        AuditStorePort auditStore,
        AuditDispatcherProperties properties,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.jdbc = jdbc;
        this.auditStore = auditStore;
        this.properties = properties;
        this.clock = clock;
        this.successCounter = meterRegistry.counter("crm.audit.dispatch.success");
        this.failureCounter = meterRegistry.counter("crm.audit.dispatch.failure");
        this.permanentFailureCounter = meterRegistry.counter("crm.audit.dispatch.failed_permanent");
        this.redriveCounter = meterRegistry.counter("crm.audit.dispatch.redrive");
        this.meterRegistry = meterRegistry;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int dispatchPendingAuditEvents() {
        Instant now = clock.instant();
        List<OutboxAuditRow> pendingRows = jdbc.query("""
            SELECT o.event_id, o.attempt_count,
                   o.deduplication_key, e.correlation_id, e.legal_entity_id, e.actor_id, e.client_id,
                   e.action, e.outcome, e.occurred_at, e.encryption_key_id, e.encrypted_change_data
            FROM audit_outbox o
            JOIN audit_event e ON o.event_id = e.event_id
            WHERE o.delivery_state = 'PENDING' AND o.available_at <= ?
            ORDER BY o.available_at ASC
            LIMIT ?
            FOR UPDATE OF o SKIP LOCKED
            """,
            (rs, rowNum) -> new OutboxAuditRow(
                rs.getObject("event_id", UUID.class),
                rs.getInt("attempt_count"),
                new AuditEvent(
                    rs.getObject("event_id", UUID.class),
                    rs.getString("deduplication_key"),
                    rs.getString("correlation_id"),
                    rs.getString("legal_entity_id"),
                    rs.getString("actor_id"),
                    rs.getObject("client_id", UUID.class),
                    AuditAction.valueOf(rs.getString("action")),
                    AuditOutcome.valueOf(rs.getString("outcome")),
                    rs.getTimestamp("occurred_at").toInstant(),
                    new EncryptedPayload(
                        rs.getString("encryption_key_id"),
                        rs.getBytes("encrypted_change_data")
                    )
                )
            ),
            Timestamp.from(now),
            properties.batchSize()
        );

        int processed = 0;
        for (OutboxAuditRow row : pendingRows) {
            processAuditRow(row, now);
            processed++;
        }
        return processed;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int dispatchPendingAuthorizationAuditEvents() {
        Instant now = clock.instant();
        List<OutboxAuthAuditRow> pendingRows = jdbc.query("""
            SELECT o.event_id, o.attempt_count,
                   o.deduplication_key, e.correlation_id, e.legal_entity_id, e.actor_reference,
                   e.outcome, e.reason, e.occurred_at
            FROM authorization_audit_outbox o
            JOIN authorization_audit_event e ON o.event_id = e.event_id
            WHERE o.delivery_state = 'PENDING' AND o.available_at <= ?
            ORDER BY o.available_at ASC
            LIMIT ?
            FOR UPDATE OF o SKIP LOCKED
            """,
            (rs, rowNum) -> new OutboxAuthAuditRow(
                rs.getObject("event_id", UUID.class),
                rs.getInt("attempt_count"),
                new AuthorizationAuditEvent(
                    rs.getObject("event_id", UUID.class),
                    rs.getString("deduplication_key"),
                    rs.getString("correlation_id"),
                    rs.getString("legal_entity_id"),
                    rs.getString("actor_reference"),
                    AuthorizationAuditOutcome.valueOf(rs.getString("outcome")),
                    rs.getString("reason"),
                    rs.getTimestamp("occurred_at").toInstant()
                )
            ),
            Timestamp.from(now),
            properties.batchSize()
        );

        int processed = 0;
        for (OutboxAuthAuditRow row : pendingRows) {
            processAuthAuditRow(row, now);
            processed++;
        }
        return processed;
    }

    public int dispatchAllPending() {
        return dispatchPendingAuditEvents() + dispatchPendingAuthorizationAuditEvents();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int redriveFailedAuditEvents() {
        Instant now = clock.instant();
        int rows = jdbc.update("""
            UPDATE audit_outbox
            SET delivery_state = 'PENDING',
                available_at = ?,
                attempt_count = 0
            WHERE delivery_state = 'FAILED'
            """,
            Timestamp.from(now)
        );
        if (rows > 0) {
            redriveCounter.increment(rows);
            log.info("Redrove {} failed audit outbox events", rows);
        }
        return rows;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int redriveFailedAuthorizationAuditEvents() {
        Instant now = clock.instant();
        int rows = jdbc.update("""
            UPDATE authorization_audit_outbox
            SET delivery_state = 'PENDING',
                available_at = ?,
                attempt_count = 0
            WHERE delivery_state = 'FAILED'
            """,
            Timestamp.from(now)
        );
        if (rows > 0) {
            redriveCounter.increment(rows);
            log.info("Redrove {} failed authorization audit outbox events", rows);
        }
        return rows;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean redriveAuditEvent(UUID eventId) {
        Instant now = clock.instant();
        int rows = jdbc.update("""
            UPDATE audit_outbox
            SET delivery_state = 'PENDING',
                available_at = ?,
                attempt_count = 0
            WHERE event_id = ? AND delivery_state = 'FAILED'
            """,
            Timestamp.from(now),
            eventId
        );
        if (rows > 0) {
            redriveCounter.increment();
            log.info("Redrove failed audit outbox event {}", eventId);
            return true;
        }
        return false;
    }

    private void processAuditRow(OutboxAuditRow row, Instant now) {
        try {
            auditStore.store(row.event());
            jdbc.update("""
                UPDATE audit_outbox
                SET delivery_state = 'DELIVERED',
                    delivered_at = ?,
                    last_attempt_at = ?,
                    attempt_count = attempt_count + 1
                WHERE event_id = ?
                """,
                Timestamp.from(now),
                Timestamp.from(now),
                row.eventId()
            );
            successCounter.increment();
            log.debug("Delivered audit event {}", row.eventId());
        } catch (Exception e) {
            int nextAttempts = row.attemptCount() + 1;
            if (e instanceof PermanentAuditDeliveryException || nextAttempts >= properties.maxDeliveryAttempts()) {
                jdbc.update("""
                    UPDATE audit_outbox
                    SET delivery_state = 'FAILED',
                        last_attempt_at = ?,
                        attempt_count = ?
                    WHERE event_id = ?
                    """,
                    Timestamp.from(now),
                    nextAttempts,
                    row.eventId()
                );
                permanentFailureCounter.increment();
                meterRegistry.counter("crm.audit.dispatch.terminal", "category", failureCategory(e)).increment();
                log.error("AUDIT ALERT: Audit outbox event {} failed permanently after {} attempts. Action: {}, LegalEntity: {}, Category: {}, Error: {}",
                    row.eventId(), nextAttempts, row.event().action(), row.event().legalEntityId(), failureCategory(e), e.getMessage());
            } else {
                long backoffMs = properties.backoffBaseMs() * (1L << (nextAttempts - 1));
                Instant nextAvailable = now.plusMillis(backoffMs);
                jdbc.update("""
                    UPDATE audit_outbox
                    SET delivery_state = 'PENDING',
                        available_at = ?,
                        last_attempt_at = ?,
                        attempt_count = ?
                    WHERE event_id = ?
                    """,
                    Timestamp.from(nextAvailable),
                    Timestamp.from(now),
                    nextAttempts,
                    row.eventId()
                );
                failureCounter.increment();
                log.warn("Transient failure dispatching audit outbox event {}, attempt {} of {}. Retrying at {}: {}",
                    row.eventId(), nextAttempts, properties.maxDeliveryAttempts(), nextAvailable, e.getMessage());
            }
        }
    }

    private void processAuthAuditRow(OutboxAuthAuditRow row, Instant now) {
        try {
            auditStore.store(row.event());
            jdbc.update("""
                UPDATE authorization_audit_outbox
                SET delivery_state = 'DELIVERED',
                    delivered_at = ?,
                    last_attempt_at = ?,
                    attempt_count = attempt_count + 1
                WHERE event_id = ?
                """,
                Timestamp.from(now),
                Timestamp.from(now),
                row.eventId()
            );
            successCounter.increment();
            log.debug("Delivered authorization audit event {}", row.eventId());
        } catch (Exception e) {
            int nextAttempts = row.attemptCount() + 1;
            if (e instanceof PermanentAuditDeliveryException || nextAttempts >= properties.maxDeliveryAttempts()) {
                jdbc.update("""
                    UPDATE authorization_audit_outbox
                    SET delivery_state = 'FAILED',
                        last_attempt_at = ?,
                        attempt_count = ?
                    WHERE event_id = ?
                    """,
                    Timestamp.from(now),
                    nextAttempts,
                    row.eventId()
                );
                permanentFailureCounter.increment();
                meterRegistry.counter("crm.audit.dispatch.terminal", "category", failureCategory(e)).increment();
                log.error("AUDIT ALERT: Authorization audit outbox event {} failed permanently after {} attempts. LegalEntity: {}, Category: {}, Error: {}",
                    row.eventId(), nextAttempts, row.event().legalEntityId(), failureCategory(e), e.getMessage());
            } else {
                long backoffMs = properties.backoffBaseMs() * (1L << (nextAttempts - 1));
                Instant nextAvailable = now.plusMillis(backoffMs);
                jdbc.update("""
                    UPDATE authorization_audit_outbox
                    SET delivery_state = 'PENDING',
                        available_at = ?,
                        last_attempt_at = ?,
                        attempt_count = ?
                    WHERE event_id = ?
                    """,
                    Timestamp.from(nextAvailable),
                    Timestamp.from(now),
                    nextAttempts,
                    row.eventId()
                );
                failureCounter.increment();
                log.warn("Transient failure dispatching authorization audit outbox event {}, attempt {} of {}. Retrying at {}: {}",
                    row.eventId(), nextAttempts, properties.maxDeliveryAttempts(), nextAvailable, e.getMessage());
            }
        }
    }

    private static String failureCategory(Exception failure) {
        return failure instanceof PermanentAuditDeliveryException permanent ? permanent.category() : "RETRY_EXHAUSTED";
    }

    record OutboxAuditRow(UUID eventId, int attemptCount, AuditEvent event) {}

    record OutboxAuthAuditRow(UUID eventId, int attemptCount, AuthorizationAuditEvent event) {}
}
