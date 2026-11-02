package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditRecordPort;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class PostgresAuditOutboxAdapter implements AuditOutboxPort, AuditRecordPort {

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

    @Override
    @Transactional(readOnly = true)
    public Optional<AuditEvent> find(String legalEntityId, UUID eventId) {
        return jdbc.query("""
            SELECT e.event_id, o.deduplication_key, e.correlation_id, e.legal_entity_id, e.actor_id,
                   e.client_id, e.action, e.outcome, e.occurred_at, e.encryption_key_id,
                   e.encrypted_change_data
            FROM audit_event e
            JOIN audit_outbox o ON o.event_id = e.event_id
            WHERE e.event_id = ? AND e.legal_entity_id = ?
            """,
            (rs, rowNum) -> new AuditEvent(
                rs.getObject("event_id", UUID.class),
                rs.getString("deduplication_key"),
                rs.getString("correlation_id"),
                rs.getString("legal_entity_id"),
                rs.getString("actor_id"),
                rs.getObject("client_id", UUID.class),
                AuditAction.valueOf(rs.getString("action")),
                AuditOutcome.valueOf(rs.getString("outcome")),
                rs.getTimestamp("occurred_at").toInstant(),
                new EncryptedPayload(rs.getString("encryption_key_id"), rs.getBytes("encrypted_change_data"))
            ),
            eventId,
            legalEntityId
        ).stream().findFirst();
    }
}
