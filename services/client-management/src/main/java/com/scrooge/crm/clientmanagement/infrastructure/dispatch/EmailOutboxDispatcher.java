package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.notification.EmailDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import com.scrooge.crm.clientmanagement.infrastructure.config.SesProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EmailOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(EmailOutboxDispatcher.class);

    private final JdbcTemplate jdbc;
    private final EmailDeliveryPort emailDelivery;
    private final PayloadEncryptionPort encryption;
    private final SesProperties properties;
    private final Clock clock;
    private final Counter successCounter;
    private final Counter failureCounter;
    private final Counter permanentFailureCounter;
    private final Counter redriveCounter;

    public EmailOutboxDispatcher(
        JdbcTemplate jdbc,
        EmailDeliveryPort emailDelivery,
        PayloadEncryptionPort encryption,
        SesProperties properties,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.jdbc = jdbc;
        this.emailDelivery = emailDelivery;
        this.encryption = encryption;
        this.properties = properties;
        this.clock = clock;
        this.successCounter = meterRegistry.counter("crm.email.dispatch.success");
        this.failureCounter = meterRegistry.counter("crm.email.dispatch.failure");
        this.permanentFailureCounter = meterRegistry.counter("crm.email.dispatch.failed_permanent");
        this.redriveCounter = meterRegistry.counter("crm.email.dispatch.redrive");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int dispatchPendingEmails() {
        Instant now = clock.instant();
        List<OutboxEmailRow> pendingRows = jdbc.query("""
            SELECT o.event_id, o.attempt_count,
                   o.deduplication_key, e.correlation_id, e.legal_entity_id, e.actor_id, e.client_id,
                   e.event_type, e.occurred_at
            FROM email_outbox o
            JOIN email_event e ON o.event_id = e.event_id
            WHERE o.delivery_state = 'PENDING' AND o.available_at <= ?
            ORDER BY o.available_at ASC
            LIMIT ?
            FOR UPDATE OF o SKIP LOCKED
            """,
            (rs, rowNum) -> new OutboxEmailRow(
                rs.getObject("event_id", UUID.class),
                rs.getInt("attempt_count"),
                rs.getString("deduplication_key"),
                rs.getString("correlation_id"),
                rs.getString("legal_entity_id"),
                rs.getString("actor_id"),
                rs.getObject("client_id", UUID.class),
                EmailEventType.valueOf(rs.getString("event_type")),
                rs.getTimestamp("occurred_at").toInstant()
            ),
            Timestamp.from(now),
            properties.batchSize()
        );

        int processed = 0;
        for (OutboxEmailRow row : pendingRows) {
            processEmailRow(row, now);
            processed++;
        }
        return processed;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int redriveFailedEmails() {
        Instant now = clock.instant();
        int rows = jdbc.update("""
            UPDATE email_outbox
            SET delivery_state = 'PENDING',
                available_at = ?,
                attempt_count = 0
            WHERE delivery_state = 'FAILED'
            """,
            Timestamp.from(now)
        );
        if (rows > 0) {
            redriveCounter.increment(rows);
            log.info("Redrove {} failed email outbox events", rows);
        }
        return rows;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean redriveEmail(UUID eventId) {
        Instant now = clock.instant();
        int rows = jdbc.update("""
            UPDATE email_outbox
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
            log.info("Redrove failed email outbox event {}", eventId);
            return true;
        }
        return false;
    }

    private void processEmailRow(OutboxEmailRow row, Instant now) {
        try {
            List<RecipientRow> recipients = jdbc.query("""
                SELECT recipient_id, address_fingerprint, encryption_key_id, encrypted_address
                FROM email_recipient
                WHERE email_event_id = ?
                """,
                (rs, rowNum) -> new RecipientRow(
                    rs.getObject("recipient_id", UUID.class),
                    rs.getString("address_fingerprint"),
                    rs.getString("encryption_key_id"),
                    rs.getBytes("encrypted_address")
                ),
                row.eventId()
            );

            // Decrypt and deduplicate equivalent email addresses (case-insensitive & trimmed)
            Set<String> distinctAddresses = new LinkedHashSet<>();
            for (RecipientRow recipient : recipients) {
                String decrypted = encryption.decrypt(new EncryptedPayload(
                    recipient.encryptionKeyId(),
                    recipient.encryptedAddress()
                ));
                if (decrypted != null && !decrypted.isBlank()) {
                    distinctAddresses.add(decrypted.strip().toLowerCase());
                }
            }

            for (String address : distinctAddresses) {
                emailDelivery.sendNotification(address, row.eventType(), row.eventId(), row.correlationId());
            }

            jdbc.update("""
                UPDATE email_outbox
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
            log.debug("Delivered email outbox event {}", row.eventId());
        } catch (Exception e) {
            int nextAttempts = row.attemptCount() + 1;
            if (nextAttempts >= properties.maxDeliveryAttempts()) {
                jdbc.update("""
                    UPDATE email_outbox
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
                log.error("EMAIL ALERT: Email outbox event {} failed permanently after {} attempts. EventType: {}, LegalEntity: {}, Error: {}",
                    row.eventId(), nextAttempts, row.eventType(), row.legalEntityId(), e.getMessage());
            } else {
                long backoffMs = properties.backoffBaseMs() * (1L << (nextAttempts - 1));
                Instant nextAvailable = now.plusMillis(backoffMs);
                jdbc.update("""
                    UPDATE email_outbox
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
                log.warn("Transient failure dispatching email outbox event {}, attempt {} of {}. Retrying at {}: {}",
                    row.eventId(), nextAttempts, properties.maxDeliveryAttempts(), nextAvailable, e.getMessage());
            }
        }
    }

    record OutboxEmailRow(
        UUID eventId,
        int attemptCount,
        String deduplicationKey,
        String correlationId,
        String legalEntityId,
        String actorId,
        UUID clientId,
        EmailEventType eventType,
        Instant occurredAt
    ) {}

    record RecipientRow(
        UUID recipientId,
        String addressFingerprint,
        String encryptionKeyId,
        byte[] encryptedAddress
    ) {}
}
