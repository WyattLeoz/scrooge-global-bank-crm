package com.scrooge.crm.clientmanagement.infrastructure.outreach;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes the client facts held by the retired outreach snapshot export once each export has
 * expired, 24 hours after it was captured. Nothing captures exports any more; this keeps their
 * payloads from outliving that window until a later release drops the export tables. Receipts hold
 * no client facts and are kept. Locking receipts with {@code SKIP LOCKED} lets a previous release's
 * cleanup run alongside this one during a rolling deployment.
 */
@Component
public class OutreachSnapshotCleanup {
    private static final int BATCH = 20;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public OutreachSnapshotCleanup(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Scheduled(cron = "15 0 * * * *", zone = "UTC")
    @Transactional(timeout = 30)
    public void clean() {
        var expired = jdbc.query("""
            SELECT r.snapshot_id FROM outreach_snapshot_receipt r
            WHERE r.expires_at <= ? AND EXISTS (
                SELECT 1 FROM outreach_snapshot_client c WHERE c.snapshot_id = r.snapshot_id)
            ORDER BY r.expires_at LIMIT ? FOR UPDATE OF r SKIP LOCKED
            """, (rs, row) -> rs.getObject(1, UUID.class),
                OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), BATCH);
        for (UUID id : expired) {
            jdbc.update("DELETE FROM outreach_snapshot_client WHERE snapshot_id = ?", id);
        }
    }
}
