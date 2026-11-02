package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.infrastructure.outreach.OutreachSnapshotCleanup;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The retired export's client facts are deleted once each export expires; receipts stay. */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class OutreachSnapshotCleanupIT {

    @Autowired OutreachSnapshotCleanup cleanup;
    @Autowired JdbcTemplate jdbc;

    @Test
    void expiredExportPayloadsAreDeletedWhileReceiptsAndUnexpiredPayloadsStay() {
        UUID expired = export("25 hours");
        UUID live = export("1 hour");

        cleanup.clean();

        assertThat(count("outreach_snapshot_client", expired)).isZero();
        assertThat(count("outreach_snapshot_client", live)).isEqualTo(2);
        assertThat(count("outreach_snapshot_receipt", expired)).isEqualTo(1);
        assertThat(count("outreach_snapshot_receipt", live)).isEqualTo(1);
    }

    private UUID export(String age) {
        UUID snapshot = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO outreach_snapshot_receipt (snapshot_id, legal_entity_id, caller_id, idempotency_key,
                schema_version, captured_at, expires_at, total_clients)
            VALUES (?, 'SG-TEST-ENTITY', 'outreach-machine', ?, 1, now() - CAST(? AS interval),
                now() - CAST(? AS interval) + interval '24 hours', 2)
            """, snapshot, UUID.randomUUID(), age, age);
        for (int i = 0; i < 2; i++) {
            jdbc.update("""
                INSERT INTO outreach_snapshot_client (snapshot_id, client_id, page_cursor, payload)
                VALUES (?, ?, ?, '{}'::jsonb)
                """, snapshot, UUID.randomUUID(), UUID.randomUUID());
        }
        return snapshot;
    }

    private long count(String table, UUID snapshot) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE snapshot_id = ?", Long.class, snapshot);
    }
}
