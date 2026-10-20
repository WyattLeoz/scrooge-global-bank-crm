package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import java.sql.Timestamp;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class PostgresAuditOutboxAdapter implements AuditOutboxPort {

    private final JdbcTemplate jdbc;

    public PostgresAuditOutboxAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void append(AuditEvent event) {
        jdbc.update("""
            INSERT INTO audit_event (
                event_id, correlation_id, legal_entity_id, actor_id, client_id,
                action, outcome, occurred_at, encryption_key_id, encrypted_change_data
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            event.eventId(),
            event.correlationId(),
            event.legalEntityId(),
            event.actorId(),
            event.clientId(),
            event.action().name(),
            event.outcome().name(),
            Timestamp.from(event.occurredAt()),
            event.changeData().keyId(),
            event.changeData().ciphertext()
        );
        jdbc.update("""
            INSERT INTO audit_outbox (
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
