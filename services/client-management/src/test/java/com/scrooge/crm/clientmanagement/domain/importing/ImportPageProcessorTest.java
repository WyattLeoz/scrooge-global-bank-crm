package com.scrooge.crm.clientmanagement.domain.importing;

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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for one bank file chunk commit. Proves that accepted upserts, rejections with their line
 * and field, the run's counts and the business-event intent are written together, and that the event
 * carries metadata only.
 */
class ImportPageProcessorTest {

    private static final Instant NOW = Instant.parse("2026-10-11T08:00:00Z");
    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";
    private static final UUID CLIENT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ACCOUNT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private final ImportRunRepository runs = mock(ImportRunRepository.class);
    private final ImportRejectionRepository rejections = mock(ImportRejectionRepository.class);
    private final BusinessEventOutboxRepository businessEvents = mock(BusinessEventOutboxRepository.class);
    private final TransactionImportService importService = mock(TransactionImportService.class);
    private final SanitizedJson json = mock(SanitizedJson.class);

    private final ImportPageProcessor processor = new ImportPageProcessor(
        runs, rejections, businessEvents, importService,
        new LegalEntityContext(ENTITY), Clock.fixed(NOW, ZoneOffset.UTC), json);

    private final ImportRun run = new ImportRun(SOURCE, ENTITY, NOW);

    @BeforeEach
    void runExists() {
        when(json.write(any())).thenReturn("{\"runId\":\"metadata-only\"}");
        when(runs.findById(any())).thenReturn(Optional.of(run));
        when(runs.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void commitsCountsRejectionsAndEventIntentTogether() {
        when(importService.apply(any())).thenReturn(
            new TransactionImportOutcome.Accepted(UUID.randomUUID(), true),
            new TransactionImportOutcome.Rejected(TransactionRejectionReason.UNKNOWN_ACCOUNT, "unknown account"));
        List<SourceLine> chunk = List.of(
            new SourceLine.Transaction(2, source("BTX-1")),
            new SourceLine.Rejected(3, new SourceRecordRejection("BTX-2", TransactionRejectionReason.INVALID_MONEY,
                "invalid", SourceRecordValidator.AMOUNT)),
            new SourceLine.Transaction(4, source("BTX-3")));

        ImportPageProcessor.ChunkCommit commit = processor.commitChunk(run.runId(), chunk, 0, true);

        assertThat(commit.processed()).isEqualTo(3);
        assertThat(commit.accepted()).isEqualTo(1);
        assertThat(commit.rejected()).isEqualTo(2);
        assertThat(commit.rejectedLines()).containsExactly(
            new ImportPageProcessor.RejectedLine(3, SourceRecordValidator.AMOUNT, "INVALID_MONEY"),
            new ImportPageProcessor.RejectedLine(4, SourceRecordValidator.ACCOUNT_ID, "UNKNOWN_ACCOUNT"));
        assertThat(run.processedCount()).isEqualTo(3);
        assertThat(run.acceptedCount()).isEqualTo(1);
        assertThat(run.rejectedCount()).isEqualTo(2);

        ArgumentCaptor<ImportRejection> rejection = ArgumentCaptor.forClass(ImportRejection.class);
        verify(rejections, times(2)).save(rejection.capture());
        assertThat(rejection.getAllValues()).extracting(ImportRejection::lineNumber).containsExactly(3, 4);
        assertThat(rejection.getAllValues()).extracting(ImportRejection::sourceRecordKey).containsExactly("BTX-2", "BTX-3");

        ArgumentCaptor<BusinessEventOutbox> event = ArgumentCaptor.forClass(BusinessEventOutbox.class);
        verify(businessEvents).save(event.capture());
        assertThat(event.getValue().eventType()).isEqualTo("TransactionsImported");
        assertThat(event.getValue().payload()).contains("\"runId\"").doesNotContain("amount", "currency", "SGD");
    }

    @Test
    void aReplayedRecordCountsAsReadButNotAccepted() {
        when(importService.apply(any())).thenReturn(new TransactionImportOutcome.Replayed(UUID.randomUUID()));

        ImportPageProcessor.ChunkCommit commit = processor.commitChunk(run.runId(),
            List.of(new SourceLine.Transaction(2, source("BTX-1"))), 0, false);

        assertThat(commit.processed()).isEqualTo(1);
        assertThat(commit.accepted()).isZero();
        assertThat(commit.rejected()).isZero();
    }

    private static SourceTransaction source(String bankTransactionId) {
        return new SourceTransaction(SOURCE, bankTransactionId, CLIENT_ID, ACCOUNT_ID, ENTITY,
            TransactionType.DEPOSIT, new BigDecimal("10.0000"), "SGD", NOW.minusSeconds(3600),
            TransactionStatus.PENDING, NOW.minusSeconds(3600));
    }
}
