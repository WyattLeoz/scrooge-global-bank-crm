package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import static java.util.stream.Collectors.joining;

import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.ResetResponse;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Clears resettable Client Management tables in the dedicated validation database.
 *
 * <p>Every table is truncated explicitly from an allowlisted inventory — never a wildcard, never a
 * schema drop, and never Flyway's metadata. {@code TRUNCATE ... RESTART IDENTITY} is used because
 * several tables are append-only at the row level (UPDATE/DELETE triggers); it is the only
 * sanctioned way to clear them, and listing every table means no {@code CASCADE} is needed.
 */
@Service
@Profile("local-console")
public class LocalDatabaseResetService {

    static final String SCHEMA = "client_management";

    /**
     * The retired outreach snapshot export's tables, left as they are until a later release drops them;
     * {@code OutreachSnapshotCleanup} still deletes expired payloads.
     */
    public static final List<String> PRESERVED_TABLES = List.of(
        "outreach_snapshot_receipt", "outreach_snapshot_client"
    );

    /** Reset inventory; together with PRESERVED_TABLES it covers the migrated schema exactly. */
    public static final List<String> TABLES = List.of(
        "client",
        "client_note",
        "client_reminder_state",
        "client_verification_token",
        "client_document",
        "bank_account",
        "bank_transaction",
        "import_checkpoint",
        "import_run",
        "import_rejection",
        "business_event_outbox",
        "account_migration_ledger",
        "account_migration_outbox_ledger",
        "account_audit_outbox",
        "account_reservation_commit_outbox",
        "account_notification_outbox",
        "audit_event",
        "audit_outbox",
        "email_event",
        "email_recipient",
        "email_outbox",
        "authorization_audit_event",
        "authorization_audit_outbox",
        "client_lifecycle_reservation",
        "transaction_read_audit_outbox",
        "import_audit_outbox",
        "synthetic_identity_evidence",
        "verification_review",
        "verification_evidence_reference",
        "agent_assignment_guard",
        "agent_promotion_transition",
        "promotion_transfer_receipt",
        "client_reassignment_receipt"
    );

    private final JdbcTemplate jdbc;
    private final LocalDatabaseGuard guard;
    private final Clock clock;

    public LocalDatabaseResetService(JdbcTemplate jdbc, LocalDatabaseGuard guard, Clock clock) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.clock = clock;
    }

    @Transactional
    public ResetResponse reset(String reason) {
        guard.requireDedicatedValidationDatabase();
        Map<String, Long> deleted = counts();
        String tables = TABLES.stream().map(table -> SCHEMA + "." + table).collect(joining(", "));
        jdbc.execute("TRUNCATE TABLE " + tables + " RESTART IDENTITY");
        return new ResetResponse(TABLES, deleted, clock.instant().toString());
    }

    public Map<String, Long> counts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : TABLES) {
            Long count = jdbc.queryForObject("SELECT count(*) FROM " + SCHEMA + "." + table, Long.class);
            counts.put(table, count == null ? 0L : count);
        }
        return counts;
    }
}
