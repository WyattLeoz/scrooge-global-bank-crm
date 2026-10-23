package com.scrooge.crm.engagementoutreach.infrastructure.usermanagement;

import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Concurrent dispatchers and redrives always use the first committed envelope, including its key ID. */
@Repository
public class JdbcAuditEnvelopeStore implements AuditEnvelopeStore {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public JdbcAuditEnvelopeStore(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public String getOrCreate(UUID eventId, Supplier<String> envelope) {
        return transaction.execute(status -> {
            var existing = jdbc.queryForList(
                    "SELECT request_body FROM shared_audit_envelope WHERE event_id = ?", String.class, eventId);
            if (!existing.isEmpty()) {
                return existing.getFirst();
            }
            jdbc.update("INSERT INTO shared_audit_envelope(event_id, request_body) VALUES (?, ?) "
                    + "ON CONFLICT (event_id) DO NOTHING", eventId, envelope.get());
            return jdbc.queryForObject("SELECT request_body FROM shared_audit_envelope WHERE event_id = ?",
                    String.class, eventId);
        });
    }
}
