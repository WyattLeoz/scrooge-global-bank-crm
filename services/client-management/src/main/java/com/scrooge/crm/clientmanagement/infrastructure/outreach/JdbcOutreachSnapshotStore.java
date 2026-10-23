package com.scrooge.crm.clientmanagement.infrastructure.outreach;

import com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshot;
import com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshotStore;
import com.scrooge.crm.clientmanagement.domain.outreach.SnapshotException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** All source reads and materialization share one repeatable-read snapshot, never an HTTP session. */
@Repository
public class JdbcOutreachSnapshotStore implements OutreachSnapshotStore {
    private static final String CAPTURE = """
        INSERT INTO outreach_snapshot_client(snapshot_id, client_id, page_cursor, payload)
        SELECT ?, c.client_id, gen_random_uuid(), jsonb_build_object(
            'clientId', c.client_id, 'legalEntityId', c.legal_entity_id,
            'owningAgentId', c.owning_agent_id, 'displayName', c.first_name || ' ' || c.last_name,
            'dateOfBirth', c.date_of_birth,
            'relationshipStart', (c.created_at AT TIME ZONE 'Asia/Singapore')::date,
            'clientLifecycle', c.lifecycle, 'verificationStatus', c.verification_status,
            'accountTypes', coalesce(a.types, ARRAY[]::varchar[]),
            'activeAccountCount', a.n,
            'totalInitialDeposit', coalesce(a.deposit, 0.0000)::text)
        FROM client c
        CROSS JOIN LATERAL (
            SELECT array_agg(DISTINCT b.account_type ORDER BY b.account_type) AS types,
                   count(*)::integer AS n,
                   sum(b.initial_deposit) FILTER (WHERE b.currency = 'SGD') AS deposit
            FROM bank_account b
            WHERE b.client_id = c.client_id AND b.legal_entity_id = c.legal_entity_id
              AND b.deleted_at IS NULL
        ) a
        WHERE c.legal_entity_id = ?
        """;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ObjectMapper mapper;
    private final TransactionTemplate captureTransaction;
    private final TransactionTemplate readTransaction;
    private final TransactionTemplate cleanupTransaction;

    public JdbcOutreachSnapshotStore(JdbcTemplate jdbc, PlatformTransactionManager manager,
            Clock clock, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.mapper = mapper;
        captureTransaction = transaction(manager, TransactionDefinition.ISOLATION_REPEATABLE_READ);
        readTransaction = transaction(manager, TransactionDefinition.ISOLATION_REPEATABLE_READ);
        cleanupTransaction = transaction(manager, TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    private static TransactionTemplate transaction(PlatformTransactionManager manager, int isolation) {
        var transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(isolation);
        transaction.setTimeout(30);
        return transaction;
    }

    @Override
    public OutreachSnapshot.Created capture(String entity, String caller, UUID key) {
        // A concurrent same-key INSERT can invalidate a repeatable-read snapshot (40001).
        // Retry the entire transaction, never only the materialization statement.
        for (int attempt = 0; ; attempt++) {
            try {
                return captureTransaction.execute(status -> captureOnce(entity, caller, key));
            } catch (DataAccessException failure) {
                if (attempt >= 2 || !serializationFailure(failure)) throw failure;
            }
        }
    }

    private OutreachSnapshot.Created captureOnce(String entity, String caller, UUID key) {
        Instant captured = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var existing = jdbc.query("""
            SELECT * FROM outreach_snapshot_receipt
            WHERE legal_entity_id = ? AND caller_id = ? AND idempotency_key = ?
            """, (rs, row) -> manifest(rs), entity, caller, key);
        if (!existing.isEmpty()) {
            requireLive(existing.getFirst());
            return new OutreachSnapshot.Created(existing.getFirst(), true);
        }
        UUID id = UUID.randomUUID();
        var manifest = new OutreachSnapshot.Manifest(1, id, entity, captured,
                captured.plus(Duration.ofHours(24)), 0);
        int inserted = jdbc.update("""
            INSERT INTO outreach_snapshot_receipt
            (snapshot_id, legal_entity_id, caller_id, idempotency_key, schema_version,
             captured_at, expires_at, total_clients) VALUES (?, ?, ?, ?, 1, ?, ?, 0)
            ON CONFLICT (legal_entity_id, caller_id, idempotency_key) DO NOTHING
            """, id, entity, caller, key, OffsetDateTime.ofInstant(captured, java.time.ZoneOffset.UTC),
                OffsetDateTime.ofInstant(manifest.expiresAt(), java.time.ZoneOffset.UTC));
        if (inserted != 1) throw new org.springframework.dao.CannotSerializeTransactionException(
                "Concurrent snapshot creation requires a new read snapshot");
        // Source constraints guarantee required fields/nonnegative deposits; additionally guard DOB.
        Boolean invalid = jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM client WHERE legal_entity_id = ? AND date_of_birth >
                (CAST(? AS timestamptz) AT TIME ZONE 'Asia/Singapore')::date)
            """, Boolean.class, entity, OffsetDateTime.ofInstant(captured, java.time.ZoneOffset.UTC));
        if (Boolean.TRUE.equals(invalid)) throw new SnapshotException(SnapshotException.Kind.INVALID_SOURCE);
        int count = jdbc.update(CAPTURE, id, entity);
        jdbc.update("UPDATE outreach_snapshot_receipt SET total_clients = ? WHERE snapshot_id = ?", count, id);
        return new OutreachSnapshot.Created(new OutreachSnapshot.Manifest(1, id, entity, captured,
                manifest.expiresAt(), count), false);
    }

    @Override
    public OutreachSnapshot.Manifest manifest(String entity, String caller, UUID id) {
        return readTransaction.execute(status -> ownedManifest(entity, caller, id));
    }

    @Override
    public OutreachSnapshot.Page page(String entity, String caller, UUID id, UUID cursor, int size) {
        return readTransaction.execute(status -> {
            var manifest = ownedManifest(entity, caller, id);
            UUID after = null;
            if (cursor != null) {
                var positions = jdbc.query("""
                    SELECT client_id FROM outreach_snapshot_client WHERE snapshot_id = ? AND page_cursor = ?
                    """, (rs, row) -> rs.getObject(1, UUID.class), id, cursor);
                if (positions.isEmpty()) throw new SnapshotException(SnapshotException.Kind.INVALID_REQUEST);
                after = positions.getFirst();
            }
            var rows = jdbc.query("""
                SELECT payload::text, page_cursor FROM outreach_snapshot_client
                WHERE snapshot_id = ? AND (CAST(? AS uuid) IS NULL OR client_id > ?)
                ORDER BY client_id LIMIT ?
                """, (rs, row) -> new FactRow(mapper.readValue(rs.getString(1), OutreachSnapshot.ClientFacts.class),
                    rs.getObject(2, UUID.class)), id, after, after, size + 1);
            List<FactRow> included = rows.stream().limit(size).toList();
            String next = rows.size() > size ? included.getLast().cursor().toString() : null;
            return new OutreachSnapshot.Page(1, id, entity, manifest.capturedAt(), manifest.expiresAt(),
                    manifest.totalClients(), included.stream().map(FactRow::facts).toList(), next);
        });
    }

    private OutreachSnapshot.Manifest ownedManifest(String entity, String caller, UUID id) {
        var found = jdbc.query("""
            SELECT * FROM outreach_snapshot_receipt
            WHERE snapshot_id = ? AND legal_entity_id = ? AND caller_id = ?
            """, (rs, row) -> manifest(rs), id, entity, caller);
        if (found.isEmpty()) throw new SnapshotException(SnapshotException.Kind.NOT_FOUND);
        var manifest = found.getFirst();
        requireLive(manifest);
        return manifest;
    }

    private void requireLive(OutreachSnapshot.Manifest manifest) {
        if (!clock.instant().isBefore(manifest.expiresAt()))
            throw new SnapshotException(SnapshotException.Kind.EXPIRED);
    }

    @Override
    public int cleanExpiredPayloads() {
        return cleanupTransaction.execute(status -> {
            var expired = jdbc.query("""
                SELECT r.snapshot_id FROM outreach_snapshot_receipt r
                WHERE r.expires_at <= ? AND EXISTS (
                    SELECT 1 FROM outreach_snapshot_client c WHERE c.snapshot_id = r.snapshot_id)
                ORDER BY r.expires_at LIMIT 20 FOR UPDATE OF r SKIP LOCKED
                """, (rs, row) -> rs.getObject(1, UUID.class),
                    OffsetDateTime.ofInstant(clock.instant(), java.time.ZoneOffset.UTC));
            int removed = 0;
            for (UUID id : expired)
                removed += jdbc.update("DELETE FROM outreach_snapshot_client WHERE snapshot_id = ?", id);
            return removed;
        });
    }

    private static OutreachSnapshot.Manifest manifest(ResultSet rs) throws SQLException {
        return new OutreachSnapshot.Manifest(rs.getInt("schema_version"), rs.getObject("snapshot_id", UUID.class),
                rs.getString("legal_entity_id"), rs.getObject("captured_at", OffsetDateTime.class).toInstant(),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant(), rs.getInt("total_clients"));
    }
    private static boolean serializationFailure(Throwable failure) {
        if (failure instanceof org.springframework.dao.CannotSerializeTransactionException) return true;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && ("40001".equals(sql.getSQLState())
                    || "40P01".equals(sql.getSQLState()))) return true;
        }
        return false;
    }
    private record FactRow(OutreachSnapshot.ClientFacts facts, UUID cursor) { }
}
