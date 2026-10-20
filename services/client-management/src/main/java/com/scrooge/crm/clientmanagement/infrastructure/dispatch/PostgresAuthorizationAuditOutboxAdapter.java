package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutboxPort;
import java.sql.Timestamp;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class PostgresAuthorizationAuditOutboxAdapter implements AuthorizationAuditOutboxPort {

    private final JdbcTemplate jdbc;

    public PostgresAuthorizationAuditOutboxAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void append(AuthorizationAuditEvent event) {
        jdbc.update("""
            INSERT INTO authorization_audit_event (
                event_id, correlation_id, legal_entity_id, actor_reference, outcome, reason, occurred_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            event.eventId(),
            event.correlationId(),
            event.legalEntityId(),
            event.actorReference(),
            event.outcome().name(),
            event.reason(),
            Timestamp.from(event.occurredAt())
        );
        jdbc.update("""
            INSERT INTO authorization_audit_outbox (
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
