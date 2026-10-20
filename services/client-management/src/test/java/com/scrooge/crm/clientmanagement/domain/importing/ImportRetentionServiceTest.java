package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.importing.ImportRejection;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRejectionRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRetentionService;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunRepository;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The retention sweep deletes only expired operational import data. Import checkpoints and every
 * audit outbox are never selected, so transaction history, resume state, and the security audit
 * trail survive import retention.
 */
class ImportRetentionServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-11T00:00:00Z");

    private final ImportRunRepository runs = mock(ImportRunRepository.class);
    private final ImportRejectionRepository rejections = mock(ImportRejectionRepository.class);
    private final ImportRetentionService service = new ImportRetentionService(
        runs, rejections, Clock.fixed(NOW, ZoneOffset.UTC), new SimpleMeterRegistry());

    @Test
    void deletesExpiredRunsAndRejectionsOnly() {
        ImportRun expiredRun = new ImportRun("CORE-BANK", "SG-TEST-ENTITY", null, NOW.minus(ImportRun.RETENTION));
        ImportRejection expiredRejection = new ImportRejection(expiredRun.runId(), "CORE-BANK", "SG-TEST-ENTITY",
            "BTX-1", TransactionRejectionReason.INVALID_MONEY.name(), "invalid", null,
            NOW.minus(ImportRejection.RETENTION));
        when(runs.findByExpiresAtBefore(NOW)).thenReturn(List.of(expiredRun));
        when(rejections.findByExpiresAtBefore(NOW)).thenReturn(List.of(expiredRejection));

        int purged = service.purgeExpired();

        assertThat(purged).isEqualTo(1);
        verify(rejections).deleteAll(List.of(expiredRejection));
        verify(runs).deleteAll(List.of(expiredRun));
    }

    @Test
    void deletesNothingWhenNoOperationalDataIsExpired() {
        when(runs.findByExpiresAtBefore(NOW)).thenReturn(List.of());
        when(rejections.findByExpiresAtBefore(NOW)).thenReturn(List.of());

        int purged = service.purgeExpired();

        assertThat(purged).isZero();
        verify(runs, never()).deleteAll(org.mockito.ArgumentMatchers.anyList());
        verify(rejections, never()).deleteAll(org.mockito.ArgumentMatchers.anyList());
    }
}
