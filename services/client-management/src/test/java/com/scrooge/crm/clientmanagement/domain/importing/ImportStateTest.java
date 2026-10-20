package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpoint;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRejection;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationLedgerEntry;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutbox;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImportStateTest {

    private static final Instant NOW = Instant.parse("2026-10-08T08:00:00Z");

    @Test
    void checkpointAdvancesOpaqueCursorAndTracksRun() {
        ImportCheckpoint checkpoint = new ImportCheckpoint("CORE-BANK", "SG-TEST-ENTITY", NOW);
        UUID runId = UUID.randomUUID();

        checkpoint.advance("opaque-cursor-1", runId, NOW.plusSeconds(60));

        assertThat(checkpoint.committedCursor()).isEqualTo("opaque-cursor-1");
        assertThat(checkpoint.lastRunId()).isEqualTo(runId);
        assertThat(checkpoint.updatedAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void importRunAccumulatesCountsAndMarksPartialSuccess() {
        ImportRun run = new ImportRun("CORE-BANK", "SG-TEST-ENTITY", null, NOW);

        run.recordPage(10, 8, 2, "cursor-page-1");
        run.complete(ImportRunStatus.PARTIALLY_SUCCESSFUL, NOW.plusSeconds(30));

        assertThat(run.processedCount()).isEqualTo(10);
        assertThat(run.acceptedCount()).isEqualTo(8);
        assertThat(run.rejectedCount()).isEqualTo(2);
        assertThat(run.status()).isEqualTo(ImportRunStatus.PARTIALLY_SUCCESSFUL);
        assertThat(run.completedAt()).isNotNull();
    }

    @Test
    void importRunExpiryIsThirtyDaysAfterStart() {
        ImportRun run = new ImportRun("CORE-BANK", "SG-TEST-ENTITY", null, NOW);

        assertThat(run.expiresAt()).isEqualTo(NOW.plus(ImportRun.RETENTION));
    }

    @Test
    void importRunRejectsRunningAsTerminalStatus() {
        ImportRun run = new ImportRun("CORE-BANK", "SG-TEST-ENTITY", null, NOW);

        assertThatThrownBy(() -> run.complete(ImportRunStatus.RUNNING, NOW))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectionExpiryIsThirtyDaysAndRequiresReason() {
        ImportRejection rejection = new ImportRejection(UUID.randomUUID(), "CORE-BANK", "SG-TEST-ENTITY",
            "BTX-1", TransactionRejectionReason.INVALID_MONEY.name(), "amount must be positive", null, NOW);

        assertThat(rejection.expiresAt()).isEqualTo(NOW.plus(ImportRejection.RETENTION));

        assertThatThrownBy(() -> new ImportRejection(UUID.randomUUID(), "CORE-BANK", "SG-TEST-ENTITY",
            "BTX-1", " ", null, null, NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void businessEventOutboxStoresMetadataOnlyAndDeliversIdempotently() {
        UUID aggregateId = UUID.randomUUID();
        BusinessEventOutbox event = new BusinessEventOutbox(
            "TransactionsImported", "ImportRun", aggregateId, "SG-TEST-ENTITY",
            "{\"runId\":\"" + aggregateId + "\",\"acceptedCount\":8}", "transactions-imported:" + aggregateId, NOW);

        assertThat(event.deliveryState()).isEqualTo("PENDING");
        assertThat(event.payload()).doesNotContain("amount");
        assertThat(event.availableAt()).isEqualTo(NOW);

        event.attempted(NOW.plusSeconds(4));
        event.delivered(NOW.plusSeconds(5));
        assertThat(event.deliveryState()).isEqualTo("DELIVERED");
        assertThat(event.deliveredAt()).isEqualTo(NOW.plusSeconds(5));
    }

    @Test
    void migrationLedgerRequiresSha256Digest() {
        assertThatThrownBy(() -> new AccountMigrationLedgerEntry("ACCOUNT-DB", "SG-TEST-ENTITY",
            UUID.randomUUID(), UUID.randomUUID(), "not-a-digest", NOW))
            .isInstanceOf(IllegalArgumentException.class);

        AccountMigrationLedgerEntry entry = new AccountMigrationLedgerEntry("ACCOUNT-DB", "SG-TEST-ENTITY",
            UUID.randomUUID(), UUID.randomUUID(), "a".repeat(64), NOW);
        assertThat(entry.contentDigest()).hasSize(64);
    }
}
