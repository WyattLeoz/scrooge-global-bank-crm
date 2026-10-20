package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.importing.ConcurrentImportException;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpoint;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointStore;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRejection;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRejectionRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunRepository;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePage;
import com.scrooge.crm.clientmanagement.domain.importing.SourceRecordRejection;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.shared.SanitizedJson;
import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionImportOutcome;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionImportService;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for one page commit. Proves that accepted upserts, sanitized rejections, page counts,
 * business-event intent, and the next cursor are written together, and that a stale cursor (another
 * run already advanced it) aborts the commit without writing anything.
 */
class ImportPageProcessorTest {

    private static final Instant NOW = Instant.parse("2026-10-11T08:00:00Z");
    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";
    private static final UUID CLIENT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ACCOUNT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private final ImportRunRepository runs = mock(ImportRunRepository.class);
    private final ImportCheckpointRepository checkpoints = mock(ImportCheckpointRepository.class);
    private final ImportRejectionRepository rejections = mock(ImportRejectionRepository.class);
    private final BusinessEventOutboxRepository businessEvents = mock(BusinessEventOutboxRepository.class);
    private final TransactionImportService importService = mock(TransactionImportService.class);
    private final ImportCheckpointStore checkpointStore = mock(ImportCheckpointStore.class);
    private final SanitizedJson json = mock(SanitizedJson.class);

    private final ImportPageProcessor processor = new ImportPageProcessor(
        runs, checkpoints, checkpointStore, rejections, businessEvents, importService,
        new LegalEntityContext(ENTITY), Clock.fixed(NOW, ZoneOffset.UTC), json);

    private final UUID runId = UUID.randomUUID();

    @BeforeEach
    void runExists() {
        when(json.write(any())).thenReturn("{\"runId\":\"metadata-only\"}");
        ImportRun run = new ImportRun(SOURCE, ENTITY, null, NOW);
        when(runs.findById(any())).thenReturn(Optional.of(run));
        when(runs.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(checkpointStore.acquire(any(), any())).thenReturn(new ImportCheckpoint(SOURCE, ENTITY, NOW));
    }

    @Test
    void commitsCountsCursorRejectionsAndEventIntentTogether() {
        when(importService.apply(any())).thenReturn(
            new TransactionImportOutcome.Accepted(UUID.randomUUID(), true));
        SourceChangePage page = new SourceChangePage(
            List.of(source("BTX-1")),
            List.of(new SourceRecordRejection("BTX-2", TransactionRejectionReason.INVALID_MONEY, "invalid")),
            "cursor-page-2", true);

        ImportPageProcessor.PageCommit commit = processor.commitPage(runId, null, page, 1);

        assertThat(commit.processed()).isEqualTo(2);
        assertThat(commit.accepted()).isEqualTo(1);
        assertThat(commit.rejected()).isEqualTo(1);
        assertThat(commit.committedCursor()).isEqualTo("cursor-page-2");

        ArgumentCaptor<ImportRejection> rejection = ArgumentCaptor.forClass(ImportRejection.class);
        verify(rejections).save(rejection.capture());
        assertThat(rejection.getValue().reasonCode()).isEqualTo(TransactionRejectionReason.INVALID_MONEY.name());
        assertThat(rejection.getValue().sourceRecordKey()).isEqualTo("BTX-2");

        ArgumentCaptor<BusinessEventOutbox> event = ArgumentCaptor.forClass(BusinessEventOutbox.class);
        verify(businessEvents).save(event.capture());
        assertThat(event.getValue().eventType()).isEqualTo("TransactionsImported");
        assertThat(event.getValue().payload()).contains("\"runId\"").doesNotContain("amount", "currency", "SGD");

        verify(checkpoints).save(any(ImportCheckpoint.class));
    }

    @Test
    void advancingAgainstAStaleCursorAbortsWithoutWritingAnything() {
        ImportCheckpoint alreadyAdvanced = new ImportCheckpoint(SOURCE, ENTITY, NOW);
        alreadyAdvanced.advance("cursor-page-3", UUID.randomUUID(), NOW);
        when(checkpointStore.acquire(any(), any())).thenReturn(alreadyAdvanced);
        SourceChangePage page = new SourceChangePage(List.of(source("BTX-1")), List.of(), "cursor-page-2", true);

        assertThatThrownBy(() -> processor.commitPage(runId, "cursor-page-1", page, 1))
            .isInstanceOf(ConcurrentImportException.class);

        verify(importService, never()).apply(any());
        verify(rejections, never()).save(any());
        verify(businessEvents, never()).save(any());
    }

    @Test
    void firstPageUsesANullExpectedCursor() {
        when(importService.apply(any())).thenReturn(new TransactionImportOutcome.Replayed(UUID.randomUUID()));
        SourceChangePage page = new SourceChangePage(List.of(source("BTX-1")), List.of(), null, false);

        ImportPageProcessor.PageCommit commit = processor.commitPage(runId, null, page, 1);

        assertThat(commit.processed()).isEqualTo(1);
        assertThat(commit.accepted()).isZero();
        assertThat(commit.rejected()).isZero();
        assertThat(commit.committedCursor()).isNull();
    }

    private static SourceTransaction source(String bankTransactionId) {
        return new SourceTransaction(SOURCE, bankTransactionId, CLIENT_ID, ACCOUNT_ID, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", NOW.minusSeconds(3600),
            TransactionStatus.PENDING, NOW.minusSeconds(3600));
    }
}
