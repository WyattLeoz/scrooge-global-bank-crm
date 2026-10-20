package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailRecipient;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import java.sql.Timestamp;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class PostgresNotificationOutboxAdapter implements NotificationOutboxPort {

    private final JdbcTemplate jdbc;

    public PostgresNotificationOutboxAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void append(EmailEvent event) {
        jdbc.update("""
            INSERT INTO email_event (
                event_id, correlation_id, legal_entity_id, actor_id, client_id, event_type, occurred_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            event.eventId(),
            event.correlationId(),
            event.legalEntityId(),
            event.actorId(),
            event.clientId(),
            event.eventType().name(),
            Timestamp.from(event.occurredAt())
        );
        for (EmailRecipient recipient : event.recipients()) {
            jdbc.update("""
                INSERT INTO email_recipient (
                    recipient_id, email_event_id, address_fingerprint, encryption_key_id, encrypted_address
                ) VALUES (?, ?, ?, ?, ?)
                """,
                recipient.recipientId(),
                event.eventId(),
                recipient.addressFingerprint(),
                recipient.encryptedAddress().keyId(),
                recipient.encryptedAddress().ciphertext()
            );
        }
        jdbc.update("""
            INSERT INTO email_outbox (
                event_id, deduplication_key, delivery_state, attempt_count, created_at, available_at
            ) VALUES (?, ?, 'PENDING', 0, ?, ?)
            """,
            event.eventId(),
            event.deduplicationKey(),
            Timestamp.from(event.occurredAt()),
            Timestamp.from(event.occurredAt())
        );
    }
}
