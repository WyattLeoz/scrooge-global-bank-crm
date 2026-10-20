package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAccessPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Local replacement for the shared-audit activity read, active only under {@code local-console}.
 *
 * <p>Client mutations already write durable local audit intent to {@code audit_event}; this adapter
 * reads those rows back so the activity view is populated without a running User Management service.
 * The result is simulated shared delivery, not a proof of production integration: it reads only this
 * service's own outbox, preserving the recorded actor, action, outcome and correlation id. The
 * production adapter is untouched and remains the default outside this profile.
 */
@Component
@Primary
@Profile("local-console")
public class LocalAuditActivityAdapter implements AuditAccessPort {

    private static final String SCHEMA = LocalDatabaseResetService.SCHEMA;

    private final JdbcTemplate jdbc;

    public LocalAuditActivityAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Page<ClientActivitySummary> findClientActivity(String legalEntityId, UUID clientId, Pageable pageable) {
        Long total = jdbc.queryForObject(
            "SELECT count(*) FROM " + SCHEMA + ".audit_event WHERE legal_entity_id = ? AND client_id = ?",
            Long.class, legalEntityId, clientId);
        List<ClientActivitySummary> items = jdbc.query(
            "SELECT event_id, client_id, actor_id, action, outcome, occurred_at, correlation_id FROM " + SCHEMA
                + ".audit_event WHERE legal_entity_id = ? AND client_id = ? ORDER BY occurred_at DESC, event_id"
                + " LIMIT ? OFFSET ?",
            (rs, rowNum) -> new ClientActivitySummary(
                rs.getObject("event_id", UUID.class),
                rs.getObject("client_id", UUID.class),
                rs.getString("actor_id"),
                AuditAction.valueOf(rs.getString("action")),
                AuditOutcome.valueOf(rs.getString("outcome")),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rs.getString("correlation_id")
            ),
            legalEntityId, clientId, pageable.getPageSize(), pageable.getOffset());
        return new PageImpl<>(items, pageable, total == null ? 0L : total);
    }
}
