package com.scrooge.crm.engagementoutreach.infrastructure.snapshot;

import static com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed.require;
import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed;
import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFault;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Short, committed local transactions; no source HTTP request ever runs in these transactions. */
@Repository
public class SnapshotCheckpoints {
    public record Run(UUID id, UUID key, String entity, String caller, String phase,
            SnapshotFeed.Manifest manifest, String cursor, UUID lastId, int count) { }
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;
    public SnapshotCheckpoints(JdbcTemplate jdbc, ObjectMapper mapper, PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.mapper = mapper;
        tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW); tx.setTimeout(30);
    }
    public JdbcTemplate jdbc() { return jdbc; }
    public ObjectMapper mapper() { return mapper; }
    public Run startOrResume(String entity, String caller, Instant now) {
        return tx.execute(status -> {
            requireLocal(entity, caller);
            List<Run> found = jdbc.query("SELECT * FROM snapshot_sync_run WHERE phase IN ('CREATE','DOWNLOAD','READY') FOR UPDATE", this::row);
            if (!found.isEmpty()) {
                Run run = found.getFirst();
                if (!run.entity.equals(entity) || !run.caller.equals(caller)) throw new SnapshotFault(SnapshotFault.Kind.LOCAL_STATE);
                return run;
            }
            return insert(entity, caller, now);
        });
    }
    private Run insert(String entity, String caller, Instant now) {
        UUID id = UUID.randomUUID(), key = UUID.randomUUID();
        jdbc.update("INSERT INTO snapshot_sync_run(run_id, request_key, legal_entity_id, caller_id, phase, created_at) VALUES (?, ?, ?, ?, 'CREATE', ?)",
                id, key, entity, caller, time(now));
        return get(id, false);
    }
    public Run get(UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM snapshot_sync_run WHERE run_id = ?" + (lock ? " FOR UPDATE" : ""), this::row, id).getFirst();
    }
    public Run acceptManifest(Run original, SnapshotFeed.Manifest manifest, Instant now) {
        manifest.validate(original.entity, now);
        return tx.execute(status -> {
            Run run = get(original.id, true);
            if (!run.phase.equals("CREATE")) { require(manifest.equals(run.manifest)); return run; }
            jdbc.update("UPDATE snapshot_sync_run SET manifest = CAST(? AS jsonb), phase = 'DOWNLOAD' WHERE run_id = ?", json(manifest), run.id);
            return get(run.id, false);
        });
    }
    public Run stage(Run requested, SnapshotFeed.Page page, int size, Instant now) {
        requested.manifest.validate(requested.entity, now); page.validate(requested.manifest, size);
        String input = requested.cursor == null ? "" : requested.cursor;
        String digest = digest(json(page));
        return tx.execute(status -> {
            Run run = get(requested.id, true);
            var previous = jdbc.queryForList("SELECT digest FROM snapshot_sync_page WHERE run_id = ? AND cursor_key = ?", String.class, run.id, input);
            if (!previous.isEmpty()) { require(previous.getFirst().equals(digest)); return run; }
            require(run.phase.equals("DOWNLOAD") && Objects.equals(run.cursor, requested.cursor)
                    && run.manifest.equals(page.manifest()));
            UUID last = run.lastId;
            for (var facts : page.items()) {
                require(last == null || SnapshotFeed.compare(last, facts.clientId()) < 0);
                require(jdbc.queryForObject("SELECT count(*) FROM snapshot_sync_client WHERE run_id = ? AND client_id = ?", Integer.class, run.id, facts.clientId()) == 0);
                jdbc.update("INSERT INTO snapshot_sync_client(run_id, client_id, payload) VALUES (?, ?, CAST(? AS jsonb))", run.id, facts.clientId(), json(facts));
                last = facts.clientId();
            }
            int count = run.count + page.items().size();
            require(count <= run.manifest.totalClients());
            if (page.nextCursor() == null) require(count == run.manifest.totalClients());
            else {
                require(count < run.manifest.totalClients() && !page.nextCursor().equals(input));
                require(jdbc.queryForObject("SELECT count(*) FROM snapshot_sync_page WHERE run_id = ? AND cursor_key = ?", Integer.class, run.id, page.nextCursor()) == 0);
            }
            jdbc.update("INSERT INTO snapshot_sync_page(run_id, cursor_key, digest) VALUES (?, ?, ?)", run.id, input, digest);
            jdbc.update("UPDATE snapshot_sync_run SET phase = ?, next_cursor = ?, last_client_id = ?, staged_count = ? WHERE run_id = ?",
                    page.nextCursor() == null ? "READY" : "DOWNLOAD", page.nextCursor(), last, count, run.id);
            return get(run.id, false);
        });
    }
    /** Abandon and record the replacement key atomically, even after a lost 410/replacement response. */
    public Run abandonAndReplace(Run original, Instant now, String reason) {
        return tx.execute(status -> {
            Run run = get(original.id, true);
            if (List.of("CREATE", "DOWNLOAD", "READY").contains(run.phase)) {
                finish(run.id, "ABANDONED", reason, now);
                return insert(run.entity, run.caller, now);
            }
            requireLocal(run.entity, run.caller);
            var replacement = jdbc.query("SELECT * FROM snapshot_sync_run WHERE phase IN ('CREATE','DOWNLOAD','READY') FOR UPDATE", this::row);
            if (!replacement.isEmpty()) {
                Run active = replacement.getFirst();
                require(active.entity.equals(run.entity) && active.caller.equals(run.caller));
                return active;
            }
            return insert(run.entity, run.caller, now);
        });
    }
    public void reject(Run original, Instant now, String reason) {
        tx.executeWithoutResult(status -> {
            Run run = get(original.id, true);
            if (List.of("CREATE", "DOWNLOAD", "READY").contains(run.phase)) finish(run.id, "REJECTED", reason, now);
        });
    }
    void finish(UUID id, String phase, String code, Instant now) {
        jdbc.update("UPDATE snapshot_sync_run SET phase = ?, failure_code = ?, completed_at = ? WHERE run_id = ?", phase, code, time(now), id);
        jdbc.update("DELETE FROM snapshot_sync_client WHERE run_id = ?", id);
        jdbc.update("DELETE FROM snapshot_sync_page WHERE run_id = ?", id);
    }
    public void requireLocal(String entity, String caller) {
        if (entity == null || entity.isBlank() || caller == null || caller.isBlank()) throw new SnapshotFault(SnapshotFault.Kind.LOCAL_STATE);
        int invalid = jdbc.queryForObject("""
            SELECT (SELECT count(*) FROM client_profile_snapshot WHERE source <> 'SYNC' OR legal_entity_id <> ?)
                 + (SELECT count(*) FROM campaign WHERE legal_entity_id <> ?)
                 + (SELECT count(*) FROM snapshot_publication WHERE legal_entity_id <> ? OR caller_id <> ?)
            """, Integer.class, entity, entity, entity, caller);
        if (invalid != 0) throw new SnapshotFault(SnapshotFault.Kind.LOCAL_STATE);
    }
    String contentDigest(UUID id) {
        return jdbc.queryForObject("""
            SELECT encode(sha256(coalesce(string_agg(encode(sha256(payload::text::bytea), 'hex'), E'\n' ORDER BY client_id), '')::bytea), 'hex')
            FROM snapshot_sync_client WHERE run_id = ?
            """, String.class, id);
    }
    String json(Object value) { return mapper.writeValueAsString(value); }
    static String digest(String value) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    static OffsetDateTime time(Instant now) { return now.atOffset(ZoneOffset.UTC); }
    private Run row(ResultSet rs, int row) throws SQLException {
        String manifest = rs.getString("manifest");
        return new Run(rs.getObject("run_id", UUID.class), rs.getObject("request_key", UUID.class),
                rs.getString("legal_entity_id"), rs.getString("caller_id"), rs.getString("phase"),
                manifest == null ? null : mapper.readValue(manifest, SnapshotFeed.Manifest.class),
                rs.getString("next_cursor"), rs.getObject("last_client_id", UUID.class), rs.getInt("staged_count"));
    }
}
