package com.scrooge.crm.documentverification.jobs;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class JobStore {
    public record Job(UUID id, UUID clientId, UUID actorId, String hash, String objectKey, String contentType,
                      int width, int height, String status, Instant createdAt, UUID leaseId, Map<String,Object> result, String maskKey) {}
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    public JobStore(JdbcTemplate jdbc, JsonMapper json) { this.jdbc = jdbc; this.json = json; }
    public Optional<Job> find(UUID id) { return jdbc.query("SELECT * FROM document_analysis WHERE id=?", this::map, id).stream().findFirst(); }
    public Optional<Job> replay(UUID actorId, UUID clientId, String key) {
        return jdbc.query("SELECT * FROM document_analysis WHERE actor_id=? AND client_id=? AND idempotency_key=?",
            this::map, actorId, clientId, key).stream().findFirst();
    }
    public Job insert(UUID id, UUID client, UUID actor, String key, String hash, String objectKey, String type, int width, int height) {
        jdbc.update("""
            INSERT INTO document_analysis (id,client_id,actor_id,idempotency_key,sha256,object_key,content_type,width,height,status)
            VALUES (?,?,?,?,?,?,?,?,?,'QUEUED') ON CONFLICT (actor_id,client_id,idempotency_key) DO NOTHING
            """, id, client, actor, key, hash, objectKey, type, width, height);
        return replay(actor, client, key).orElseThrow();
    }
    public Optional<Job> claim() {
        // One atomic statement: safe across processes, with no network calls inside a transaction.
        jdbc.update("""
            UPDATE document_analysis SET status='FAILED', lease_id=NULL, lease_until=NULL,
              result='{"failures":["PROCESSING_FAILED"]}'::jsonb, updated_at=now()
            WHERE status='RUNNING' AND lease_until < now() AND attempts >= 3
            """);
        return jdbc.query("""
            UPDATE document_analysis SET status='RUNNING', attempts=attempts+1, lease_id=?,
              lease_until=now()+interval '180 seconds', updated_at=now()
            WHERE id=(SELECT id FROM document_analysis
              WHERE (status='QUEUED' OR (status='RUNNING' AND lease_until < now())) AND attempts < 3
              ORDER BY created_at FOR UPDATE SKIP LOCKED LIMIT 1)
            RETURNING *
            """, this::map, UUID.randomUUID()).stream().findFirst();
    }
    public boolean finish(Job job, String status, Map<String,Object> result, String maskKey) {
        return jdbc.update("""
            UPDATE document_analysis SET status=?, result=CAST(? AS jsonb), mask_key=?, lease_id=NULL,
              lease_until=NULL, updated_at=now() WHERE id=? AND lease_id=? AND lease_until >= now()
            """, status, json.writeValueAsString(result), maskKey, job.id(), job.leaseId()) == 1;
    }
    @SuppressWarnings("unchecked")
    private Job map(ResultSet row, int number) throws SQLException {
        String result = row.getString("result");
        return new Job(row.getObject("id", UUID.class), row.getObject("client_id", UUID.class), row.getObject("actor_id", UUID.class),
            row.getString("sha256"), row.getString("object_key"), row.getString("content_type"), row.getInt("width"), row.getInt("height"),
            row.getString("status"), row.getTimestamp("created_at").toInstant(), row.getObject("lease_id", UUID.class),
            result == null ? null : json.readValue(result, Map.class), row.getString("mask_key"));
    }
}
