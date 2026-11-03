package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.importing.CoreBankingException;
import com.scrooge.crm.clientmanagement.domain.importing.CoreBankingFailureCategory;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpoint;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportFailure;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunLifecycleService;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePage;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePort;
import com.scrooge.crm.clientmanagement.infrastructure.config.CoreBankingProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Unit tests for the multi-page import orchestrator. Proves first import, multi-page continuation,
 * empty completion, resume from the last committed cursor, and the failure/partial-success mapping
 * that leaves an uncommitted cursor untouched.
 */
class CoreBankingImportServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-11T08:00:00Z");
    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";

    private final SourceChangePort pageSource = mock(SourceChangePort.class);
    private final ImportCheckpointRepository checkpoints = mock(ImportCheckpointRepository.class);
    private final ImportPageProcessor pageProcessor = mock(ImportPageProcessor.class);
    private final ImportRunLifecycleService lifecycle = mock(ImportRunLifecycleService.class);

    // Another run holds the lock while this is true; each release of a held lock is counted.
    private boolean lockTaken;
    private int lockReleases;
    private final ImportRunLock lock = (source, entity) -> lockTaken
        ? Optional.empty() : Optional.of(() -> lockReleases++);

    private final CoreBankingImportService service = new CoreBankingImportService(
        pageSource, checkpoints, pageProcessor, lifecycle, lock, new LegalEntityContext(ENTITY),
        properties(), Clock.fixed(NOW, ZoneOffset.UTC), new SimpleMeterRegistry(), com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageCache.none());

    private final UUID runId = UUID.randomUUID();

    @BeforeEach
    void defaultRunPersistence() {
        when(lifecycle.start(anyString(), anyString(), any(), any())).thenReturn(runId);
        when(checkpoints.findBySourceSystemAndLegalEntityId(anyString(), anyString()))
            .thenReturn(Optional.empty());
    }

    @Test
    void firstImportProcessesEveryPageUntilCompletion() {
        stubPage(null, "cursor-1", true, 1, 0);
        stubPage("cursor-1", null, false, 1, 0);

        ImportRunSummary summary = service.importChanges().orElseThrow();

        assertThat(summary.status()).isEqualTo(ImportRunStatus.SUCCEEDED);
        assertThat(summary.processed()).isEqualTo(2);
        assertThat(summary.accepted()).isEqualTo(2);
    }

    @Test
    void aRunThatCannotTakeTheLockIsSkippedWithoutARecord() {
        lockTaken = true;

        assertThat(service.importChanges()).isEmpty();

        verify(lifecycle, never()).start(anyString(), anyString(), any(), any());
        verify(pageSource, never()).fetchPage(any());
    }

    @Test
    void theLockIsReleasedWhenTheRunEndsWhetherItSucceededOrFailed() {
        stubPage(null, null, false, 1, 0);
        service.importChanges().orElseThrow();
        assertThat(lockReleases).isEqualTo(1);

        when(pageSource.fetchPage(null)).thenThrow(
            new CoreBankingException(CoreBankingFailureCategory.UNAVAILABLE, "source down"));
        assertThat(service.importChanges().orElseThrow().status()).isEqualTo(ImportRunStatus.FAILED);
        assertThat(lockReleases).isEqualTo(2);
    }

    @Test
    void emptyCompletionIsASuccessWithNoRecords() {
        stubPage(null, null, false, 0, 0);

        ImportRunSummary summary = service.importChanges().orElseThrow();

        assertThat(summary.status()).isEqualTo(ImportRunStatus.SUCCEEDED);
        assertThat(summary.processed()).isZero();
    }

    @Test
    void resumesFromTheLastCommittedCursor() {
        ImportCheckpoint checkpoint = new ImportCheckpoint(SOURCE, ENTITY, NOW);
        checkpoint.advance("cursor-committed", UUID.randomUUID(), NOW);
        when(checkpoints.findBySourceSystemAndLegalEntityId(SOURCE, ENTITY)).thenReturn(Optional.of(checkpoint));
        stubPage("cursor-committed", null, false, 1, 0);

        service.importChanges().orElseThrow();

        verify(pageSource).fetchPage("cursor-committed");
    }

    @Test
    void mixedRejectionsMarkTheRunPartiallySuccessful() {
        stubPage(null, null, false, 1, 2);

        ImportRunSummary summary = service.importChanges().orElseThrow();

        assertThat(summary.status()).isEqualTo(ImportRunStatus.PARTIALLY_SUCCESSFUL);
    }

    @Test
    void laterPageFailureAfterACommitIsPartiallySuccessfulAndKeepsTheLastCursor() {
        stubPage(null, "cursor-1", true, 1, 0);
        when(pageSource.fetchPage("cursor-1")).thenThrow(
            new CoreBankingException(CoreBankingFailureCategory.UNAVAILABLE, "source down"));

        ImportRunSummary summary = service.importChanges().orElseThrow();

        assertThat(summary.status()).isEqualTo(ImportRunStatus.PARTIALLY_SUCCESSFUL);
        assertThat(summary.committedCursor()).isEqualTo("cursor-1");
    }

    @Test
    void firstPageFailureLeavesTheRunFailedWithNoCommittedCursor() {
        when(pageSource.fetchPage(null)).thenThrow(
            new CoreBankingException(CoreBankingFailureCategory.OAUTH_FAILURE, "no token"));

        ImportRunSummary summary = service.importChanges().orElseThrow();

        assertThat(summary.status()).isEqualTo(ImportRunStatus.FAILED);
        assertThat(summary.committedCursor()).isNull();
    }

    @Test
    void boundedRunStopsAtTheConfiguredPageCapAndDoesNotExhaustTheSource() {
        // A source that always reports more pages would loop forever without a bound.
        stubPageChainEndless();
        CoreBankingImportService bounded = new CoreBankingImportService(
            pageSource, checkpoints, pageProcessor, lifecycle, lock, new LegalEntityContext(ENTITY),
            properties(2), Clock.fixed(NOW, ZoneOffset.UTC), new SimpleMeterRegistry(), com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageCache.none());

        ImportRunSummary summary = bounded.importChanges().orElseThrow();

        // Exactly two pages are consumed; the third would exceed the bound and is never requested.
        verify(pageSource, times(2)).fetchPage(any());
        verify(pageSource, never()).fetchPage("cursor-2");
        assertThat(summary.status()).isEqualTo(ImportRunStatus.PARTIALLY_SUCCESSFUL);
        // Progress persisted to the last committed page, so the next invocation resumes at cursor-2.
        assertThat(summary.committedCursor()).isEqualTo("cursor-2");
    }

    @Test
    void boundedRunResumesFromThePersistedCursorOnTheNextInvocation() {
        stubPage(null, "cursor-1", true, 1, 0);
        stubPage("cursor-1", null, false, 1, 0);
        CoreBankingImportService bounded = new CoreBankingImportService(
            pageSource, checkpoints, pageProcessor, lifecycle, lock, new LegalEntityContext(ENTITY),
            properties(1), Clock.fixed(NOW, ZoneOffset.UTC), new SimpleMeterRegistry(), com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageCache.none());

        ImportRunSummary first = bounded.importChanges().orElseThrow();

        assertThat(first.committedCursor()).isEqualTo("cursor-1");
        verify(pageSource, never()).fetchPage("cursor-1");

        // The next hourly invocation resumes from the durable checkpoint, not from the first page.
        ImportCheckpoint checkpoint = new ImportCheckpoint(SOURCE, ENTITY, NOW);
        checkpoint.advance("cursor-1", UUID.randomUUID(), NOW);
        when(checkpoints.findBySourceSystemAndLegalEntityId(SOURCE, ENTITY)).thenReturn(Optional.of(checkpoint));

        ImportRunSummary second = bounded.importChanges().orElseThrow();

        verify(pageSource, times(1)).fetchPage("cursor-1");
        assertThat(second.status()).isEqualTo(ImportRunStatus.SUCCEEDED);
        assertThat(second.committedCursor()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"12,0,SUCCEEDED", "2,6,PARTIALLY_SUCCESSFUL", "0,6,FAILED"})
    void terminalAuditEvidenceContainsTimesAndAllProcessingCounts(int accepted, int rejected, ImportRunStatus status) {
        stubPage(null, null, false, accepted, rejected);
        ImportRunSummary summary = service.importChanges().orElseThrow();
        assertThat(summary.status()).isEqualTo(status);
        var evidence = org.mockito.ArgumentCaptor.forClass(ImportRunLifecycleService.CompletionEvidence.class);
        verify(lifecycle).complete(eq(runId), eq(status), eq(null), evidence.capture());
        assertThat(evidence.getValue().startedAt()).isEqualTo(NOW);
        assertThat(evidence.getValue().completedAt()).isEqualTo(NOW);
        assertThat(evidence.getValue().processedCount()).isEqualTo(accepted + rejected);
        assertThat(evidence.getValue().acceptedCount()).isEqualTo(accepted);
        assertThat(evidence.getValue().rejectedCount()).isEqualTo(rejected);
    }

    @ParameterizedTest
    @EnumSource(value = CoreBankingFailureCategory.class,
        names = {"UNAVAILABLE", "TIMEOUT", "MALFORMED_ENVELOPE", "UNSUPPORTED_MEDIA_TYPE"})
    void externalSourceFailuresProduceFailedRunAuditWithTheSafeReason(CoreBankingFailureCategory category) {
        when(pageSource.fetchPage(null)).thenThrow(new CoreBankingException(category, "synthetic failure"));
        ImportRunSummary summary = service.importChanges().orElseThrow();
        assertThat(summary.status()).isEqualTo(ImportRunStatus.FAILED);
        assertThat(summary.processed()).isZero();
        assertThat(summary.committedCursor()).isNull();
        var failure = org.mockito.ArgumentCaptor.forClass(ImportFailure.class);
        verify(lifecycle).complete(eq(runId), eq(ImportRunStatus.FAILED), failure.capture(), any());
        assertThat(failure.getValue()).isEqualTo(
            new ImportFailure(ImportFailure.Stage.FETCH, category.name(), "synthetic failure", 0));
    }

    @Test
    void processingExceptionRecordsFailedOutcomeWithTimesAndZeroCommittedCounts() {
        SourceChangePage page = new SourceChangePage(List.of(), List.of(), null, false);
        when(pageSource.fetchPage(null)).thenReturn(page);
        when(pageProcessor.commitPage(any(), eq(null), eq(page), anyInt()))
            .thenThrow(new IllegalStateException("synthetic persistence failure for amount 812.40",
                new IllegalArgumentException("row (SIM-3-118, 812.40)")));

        ImportRunSummary summary = service.importChanges().orElseThrow();

        assertThat(summary.status()).isEqualTo(ImportRunStatus.FAILED);
        assertThat(summary.processed()).isZero();
        assertThat(summary.accepted()).isZero();
        assertThat(summary.rejected()).isZero();
        assertThat(summary.committedCursor()).isNull();
        var evidence = org.mockito.ArgumentCaptor.forClass(ImportRunLifecycleService.CompletionEvidence.class);
        var failure = org.mockito.ArgumentCaptor.forClass(ImportFailure.class);
        verify(lifecycle).complete(eq(runId), eq(ImportRunStatus.FAILED), failure.capture(), evidence.capture());
        assertThat(failure.getValue().stage()).isEqualTo(ImportFailure.Stage.SAVE);
        assertThat(failure.getValue().category()).isEqualTo("INTERNAL_FAILURE");
        assertThat(failure.getValue().pageIndex()).isZero();
        // Exception types and where it failed, never the messages that quote the record.
        assertThat(failure.getValue().detail())
            .startsWith("IllegalStateException <- IllegalArgumentException at ")
            .doesNotContain("812.40", "SIM-3-118", "synthetic");
        assertThat(evidence.getValue().startedAt()).isEqualTo(NOW);
        assertThat(evidence.getValue().completedAt()).isEqualTo(NOW);
        assertThat(evidence.getValue().processedCount()).isZero();
        assertThat(evidence.getValue().acceptedCount()).isZero();
        assertThat(evidence.getValue().rejectedCount()).isZero();
    }

    @Test
    void aFailureAfterPagesThatSavedNothingIsFailedNotPartial() {
        stubPage(null, "cursor-1", true, 0, 3);
        when(pageSource.fetchPage("cursor-1")).thenThrow(
            new CoreBankingException(CoreBankingFailureCategory.TIMEOUT, "timed out"));

        ImportRunSummary summary = service.importChanges().orElseThrow();

        assertThat(summary.status()).isEqualTo(ImportRunStatus.FAILED);
        assertThat(summary.committedCursor()).isEqualTo("cursor-1");
        var failure = org.mockito.ArgumentCaptor.forClass(ImportFailure.class);
        verify(lifecycle).complete(eq(runId), eq(ImportRunStatus.FAILED), failure.capture(), any());
        assertThat(failure.getValue()).isEqualTo(
            new ImportFailure(ImportFailure.Stage.FETCH, "TIMEOUT", "timed out", 1));
    }

    private void stubPage(String expectedCursor, String nextCursor, boolean hasMore, int accepted, int rejected) {
        SourceChangePage page = new SourceChangePage(List.of(), List.of(), nextCursor, hasMore);
        when(pageSource.fetchPage(expectedCursor)).thenReturn(page);
        when(pageProcessor.commitPage(any(), eq(expectedCursor), eq(page), anyInt()))
            .thenReturn(new ImportPageProcessor.PageCommit(accepted + rejected, accepted, rejected, nextCursor));
    }

    /** A source that always reports a following page; only a bound can terminate the run. */
    private void stubPageChainEndless() {
        when(pageSource.fetchPage(any())).thenAnswer(invocation -> {
            String cursor = invocation.getArgument(0);
            String next = cursor == null ? "cursor-1" : "cursor-" + (Integer.parseInt(
                cursor.substring("cursor-".length())) + 1);
            return new SourceChangePage(List.of(), List.of(), next, true);
        });
        when(pageProcessor.commitPage(any(), any(), any(), anyInt())).thenAnswer(invocation ->
            new ImportPageProcessor.PageCommit(1, 1, 0, invocation.getArgument(2, SourceChangePage.class).nextCursor()));
    }

    private static CoreBankingProperties properties() {
        return properties(null);
    }

    private static CoreBankingProperties properties(Integer maxPagesPerRun) {
        return new CoreBankingProperties(URI.create("https://simulator.test"), Duration.ofSeconds(5), ENTITY,
            SOURCE, 100, 500, maxPagesPerRun);
    }
}
