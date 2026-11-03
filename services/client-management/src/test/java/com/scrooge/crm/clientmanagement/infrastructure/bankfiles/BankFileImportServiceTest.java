package com.scrooge.crm.clientmanagement.infrastructure.bankfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.importing.ImportFailure;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor.ChunkCommit;
import com.scrooge.crm.clientmanagement.domain.importing.ImportPageProcessor.RejectedLine;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunLifecycleService;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import com.scrooge.crm.clientmanagement.domain.importing.SourceLine;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFile;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileFailureCategory;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileParser;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileSourceException;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileStore;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.ClaimedBankFile;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportInvocation;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportRunLock;
import com.scrooge.crm.clientmanagement.infrastructure.serialization.JacksonSanitizedJson;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.ObjectMapper;

/**
 * The file import's decisions with a real parser, a real lifecycle over an in-memory run table and a
 * local directory store: status rules, where each file ends up, retry versus failed, the attempt
 * cap, duplicates and reused names, recovery of a dead runner's work, the lock, and the exit code.
 * Chunk persistence is stubbed; {@code BankFileImportIT} runs it against PostgreSQL.
 */
class BankFileImportServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-02T09:20:00Z");
    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";
    private static final String RECORD = "BTX-%d,11111111-1111-4111-8111-111111111111,"
        + "22222222-2222-4222-8222-222222222222,SG-TEST-ENTITY,DEPOSIT,125.50,SGD,2026-10-01T02:00:00Z,COMPLETED,"
        + "2026-10-01T02:05:00Z";

    @TempDir
    Path root;

    private final Map<UUID, ImportRun> table = new LinkedHashMap<>();
    private final ImportRunRepository runs = inMemoryRuns(table);
    private final ImportAuditRecorder audits = mock(ImportAuditRecorder.class);
    private final ImportPageProcessor processor = mock(ImportPageProcessor.class);
    private final ImportRunLifecycleService lifecycle =
        new ImportRunLifecycleService(runs, audits, new JacksonSanitizedJson(new ObjectMapper()));

    private boolean lockTaken;
    private int lockReleases;
    private final ImportRunLock lock = (source, entity) -> lockTaken
        ? Optional.empty() : Optional.of(() -> lockReleases++);

    private FaultyStore store;
    private BankFileImportService service;

    @BeforeEach
    void wire() {
        store = new FaultyStore(new LocalDirectoryBankFileStore(root));
        service = service(3, 2);
        when(processor.commitChunk(any(), any(), anyInt(), anyBoolean())).thenAnswer(call -> {
            List<SourceLine> chunk = call.getArgument(1);
            List<RejectedLine> rejected = chunk.stream().filter(SourceLine.Rejected.class::isInstance)
                .map(SourceLine.Rejected.class::cast)
                .map(line -> new RejectedLine(line.lineNumber(), line.rejection().fieldName(),
                    line.rejection().reason().name()))
                .toList();
            ImportRun run = table.get(call.<UUID>getArgument(0));
            run.recordChunk(chunk.size(), chunk.size() - rejected.size(), rejected.size());
            return new ChunkCommit(chunk.size(), chunk.size() - rejected.size(), rejected.size(), rejected);
        });
    }

    @Test
    void aCleanFileSucceedsAndIsFiledUnderProcessedWithoutAResult() throws IOException {
        drop("a.csv", file(record(1), record(2), record(3)));

        ImportInvocation invocation = service.importFiles();

        ImportRunSummary summary = invocation.runs().getFirst();
        assertThat(summary.status()).isEqualTo(ImportRunStatus.SUCCEEDED);
        assertThat(summary.processed()).isEqualTo(3);
        assertThat(invocation.exitStatus()).isZero();
        assertThat(root.resolve("processed/2026/11/02/a.csv")).exists();
        assertThat(root.resolve("processed/2026/11/02/a.csv.result.json")).doesNotExist();
        ImportRun run = table.get(summary.runId());
        assertThat(run.file()).hasValueSatisfying(details -> {
            assertThat(details.name()).isEqualTo("a.csv");
            assertThat(details.sha256()).hasSize(64);
            assertThat(details.format()).isEqualTo("CSV_V1");
            assertThat(details.expectedRecordCount()).isEqualTo(3);
        });
        assertThat(run.failure()).isEmpty();
        // Three lines in chunks of two: two chunks, the second the last.
        verify(processor).commitChunk(eq(summary.runId()), any(), eq(0), eq(true));
        verify(processor).commitChunk(eq(summary.runId()), any(), eq(1), eq(false));
        assertThat(lockReleases).isEqualTo(1);
    }

    @Test
    void filesAreImportedInNameOrderEachAsItsOwnRun() throws IOException {
        drop("b.csv", file(record(2)));
        drop("a.csv", file(record(1)));

        List<ImportRunSummary> summaries = service.importFiles().runs();

        assertThat(summaries).hasSize(2);
        assertThat(summaries).extracting(summary -> table.get(summary.runId()).file().orElseThrow().name())
            .containsExactly("a.csv", "b.csv");
    }

    @Test
    void someRejectedLinesMakeAPartialRunAndAllRejectedAFailedOne() throws IOException {
        drop("a.csv", file(record(1), record(2).replace("DEPOSIT", "TRANSFER")));
        drop("b.csv", file(record(3).replace("125.50", "-1")));

        List<ImportRunSummary> summaries = service.importFiles().runs();

        assertThat(summaries).extracting(ImportRunSummary::status)
            .containsExactly(ImportRunStatus.PARTIALLY_SUCCESSFUL, ImportRunStatus.FAILED);
        // A partial run read to its end; the file is done with. An all-rejected file goes to failed/.
        assertThat(root.resolve("processed/2026/11/02/a.csv")).exists();
        assertThat(root.resolve("failed/2026/11/02/b.csv")).exists();
        assertThat(root.resolve("failed/2026/11/02/b.csv.result.json")).content()
            .contains("\"status\":\"FAILED\"").contains("\"rejectedCount\":1")
            // The rejected amount is never copied out (as a value; a random run ID may contain "-1").
            .doesNotContain(":-1").doesNotContain("\"-1");
        assertThat(service.importFiles().exitStatus()).isZero();
    }

    @Test
    void aFailedRunMakesTheInvocationExitNonZero() throws IOException {
        drop("a.csv", "not a bank file\n");

        ImportInvocation invocation = service.importFiles();

        assertThat(invocation.runs().getFirst().status()).isEqualTo(ImportRunStatus.FAILED);
        assertThat(invocation.exitStatus()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({
        "07b-zero-bytes.csv, EMPTY_FILE",
        "04-truncated.csv, RECORD_COUNT_MISMATCH",
        "05-corrupted-encoding.csv, INVALID_ENCODING",
        "06c-xlsx-named.csv, UNSUPPORTED_FORMAT",
        "10-wrong-header.csv, INVALID_HEADER"
    })
    void aRefusedFileFailsAtValidationWithNothingSavedAndGoesToFailed(String fixture, String category)
        throws IOException {
        Files.createDirectories(root.resolve("inbound"));
        Files.copy(Path.of("demo/transaction-scenarios", fixture), root.resolve("inbound").resolve(fixture));

        ImportRunSummary summary = service.importFiles().runs().getFirst();

        ImportFailure failure = table.get(summary.runId()).failure().orElseThrow();
        assertThat(summary.status()).isEqualTo(ImportRunStatus.FAILED);
        assertThat(failure.stage()).isEqualTo(ImportFailure.Stage.VALIDATE);
        assertThat(failure.category()).isEqualTo(category);
        assertThat(failure.pageIndex()).isNull();
        verify(processor, never()).commitChunk(any(), any(), anyInt(), anyBoolean());
        assertThat(root.resolve("failed/2026/11/02").resolve(fixture)).exists();
        assertThat(root.resolve("failed/2026/11/02").resolve(fixture + ".result.json")).content()
            .contains(category);
    }

    @Test
    void theSameContentAgainIsSkippedAsADuplicateNamingTheFirstRun() throws IOException {
        drop("a.csv", file(record(1)));
        UUID first = service.importFiles().runs().getFirst().runId();
        drop("a-again.csv", file(record(1)));

        ImportInvocation invocation = service.importFiles();

        ImportRunSummary summary = invocation.runs().getFirst();
        assertThat(summary.status()).isEqualTo(ImportRunStatus.SKIPPED);
        assertThat(table.get(summary.runId()).failure()).hasValue(new ImportFailure(ImportFailure.Stage.VALIDATE,
            "DUPLICATE_FILE", "same SHA-256 as run " + first, null, null));
        assertThat(invocation.exitStatus()).isZero();
        // Only the first file's one chunk was ever saved.
        verify(processor, times(1)).commitChunk(any(), any(), anyInt(), anyBoolean());
        assertThat(root.resolve("processed/2026/11/02/a-again.csv")).exists();
        assertThat(root.resolve("processed/2026/11/02/a-again.csv.result.json")).content().contains("SKIPPED");
        verify(audits).recordRunOutcome(eq(summary.runId()), anyString(), eq(ImportRunStatus.SKIPPED),
            eq("DUPLICATE_FILE"), anyString());
    }

    @Test
    void aFileThatOnlyFailedValidationIsNotADuplicateWhenSentAgain() throws IOException {
        drop("a.csv", "not a bank file\n");
        service.importFiles();
        drop("b.csv", "not a bank file\n");

        assertThat(service.importFiles().runs().getFirst().status()).isEqualTo(ImportRunStatus.FAILED);
    }

    @Test
    void aDifferentFileReusingAnImportedNameFails() throws IOException {
        drop("a.csv", file(record(1)));
        service.importFiles();
        drop("a.csv", file(record(2)));

        ImportRunSummary summary = service.importFiles().runs().getFirst();

        assertThat(summary.status()).isEqualTo(ImportRunStatus.FAILED);
        assertThat(table.get(summary.runId()).failure().orElseThrow().category()).isEqualTo("FILE_NAME_REUSED");
        assertThat(root.resolve("failed/2026/11/02/a.csv")).exists();
    }

    @Test
    void aReadFailureReturnsTheFileUntilTheAttemptCapThenFailsIt() throws IOException {
        drop("a.csv", file(record(1)));
        store.readFailure = BankFileFailureCategory.SOURCE_UNAVAILABLE;

        for (int attempt = 1; attempt <= 2; attempt++) {
            ImportRunSummary summary = service.importFiles().runs().getFirst();
            assertThat(summary.status()).isEqualTo(ImportRunStatus.FAILED);
            assertThat(table.get(summary.runId()).failure().orElseThrow().stage()).isEqualTo(ImportFailure.Stage.FETCH);
            assertThat(root.resolve("inbound/a.csv")).as("attempt %d goes back", attempt).exists();
        }
        service.importFiles();

        assertThat(root.resolve("inbound/a.csv")).doesNotExist();
        assertThat(root.resolve("failed/2026/11/02/a.csv")).exists();
        assertThat(table.values()).hasSize(3);
    }

    @Test
    void aChunkFailureAfterACommittedChunkIsPartialAndTheFileIsTriedAgain() throws IOException {
        drop("a.csv", file(record(1), record(2), record(3)));
        doThrow(new IllegalStateException("database refused the chunk"))
            .when(processor).commitChunk(any(), any(), eq(1), anyBoolean());

        ImportRunSummary summary = service.importFiles().runs().getFirst();

        assertThat(summary.status()).isEqualTo(ImportRunStatus.PARTIALLY_SUCCESSFUL);
        assertThat(summary.processed()).isEqualTo(2);
        ImportFailure failure = table.get(summary.runId()).failure().orElseThrow();
        assertThat(failure.stage()).isEqualTo(ImportFailure.Stage.SAVE);
        assertThat(failure.category()).isEqualTo("INTERNAL_FAILURE");
        assertThat(failure.detail()).startsWith("IllegalStateException").endsWith("(chunk 2)")
            .doesNotContain("database refused");
        assertThat(root.resolve("inbound/a.csv")).exists();
    }

    @Test
    void aFirstChunkFailureIsAFailedRun() throws IOException {
        drop("a.csv", file(record(1)));
        doThrow(new IllegalStateException("x")).when(processor).commitChunk(any(), any(), eq(0), anyBoolean());

        assertThat(service.importFiles().runs().getFirst().status()).isEqualTo(ImportRunStatus.FAILED);
    }

    @Test
    void aClaimFailureLeavesTheFileInTheInbox() throws IOException {
        drop("a.csv", file(record(1)));
        store.claimFailure = BankFileFailureCategory.SOURCE_ACCESS_DENIED;

        ImportRunSummary summary = service.importFiles().runs().getFirst();

        assertThat(summary.status()).isEqualTo(ImportRunStatus.FAILED);
        assertThat(table.get(summary.runId()).failure().orElseThrow().category()).isEqualTo("SOURCE_ACCESS_DENIED");
        assertThat(root.resolve("inbound/a.csv")).exists();
    }

    @Test
    void anUnreachableStoreIsOneFailedRunWithNoFile() {
        store.listFailure = BankFileFailureCategory.SOURCE_NOT_FOUND;

        ImportInvocation invocation = service.importFiles();

        assertThat(invocation.runs()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ImportRunStatus.FAILED);
            ImportRun run = table.get(summary.runId());
            assertThat(run.file()).isEmpty();
            assertThat(run.failure().orElseThrow().stage()).isEqualTo(ImportFailure.Stage.FETCH);
            assertThat(run.failure().orElseThrow().category()).isEqualTo("SOURCE_NOT_FOUND");
        });
        assertThat(invocation.exitStatus()).isEqualTo(1);
    }

    @Test
    void anEmptyInboxRecordsNothing() {
        ImportInvocation invocation = service.importFiles();

        assertThat(invocation.runs()).isEmpty();
        assertThat(invocation.lockHeldElsewhere()).isFalse();
        assertThat(table).isEmpty();
        verify(audits, never()).recordRunStarted(any(), anyString(), any(), anyString());
    }

    @Test
    void anInvocationThatCannotTakeTheLockTouchesNothing() throws IOException {
        drop("a.csv", file(record(1)));
        lockTaken = true;

        ImportInvocation invocation = service.importFiles();

        assertThat(invocation.lockHeldElsewhere()).isTrue();
        assertThat(invocation.exitStatus()).isZero();
        assertThat(table).isEmpty();
        assertThat(root.resolve("inbound/a.csv")).exists();
    }

    @Test
    void recoveryInterruptsADeadRunnersRunAndReturnsItsFile() throws IOException {
        UUID runId = lifecycle.startFile(SOURCE, ENTITY, "a.csv", "inbound/a.csv", 10, NOW.minusSeconds(600));
        Path claimed = Files.createDirectories(root.resolve("processing").resolve(runId.toString())).resolve("a.csv");
        Files.writeString(claimed, file(record(1)));
        UUID orphan = lifecycle.start(SOURCE, ENTITY, null, NOW.minusSeconds(900));

        ImportInvocation invocation = service.importFiles();

        ImportRun interrupted = table.get(runId);
        assertThat(interrupted.status()).isEqualTo(ImportRunStatus.FAILED);
        assertThat(interrupted.failure().orElseThrow().category()).isEqualTo("INTERRUPTED");
        assertThat(interrupted.failure().orElseThrow().stage()).isEqualTo(ImportFailure.Stage.SAVE);
        assertThat(table.get(orphan).status()).isEqualTo(ImportRunStatus.FAILED);
        // The file went back to the inbox and was imported by this same invocation.
        assertThat(invocation.runs()).singleElement()
            .satisfies(summary -> assertThat(summary.status()).isEqualTo(ImportRunStatus.SUCCEEDED));
        assertThat(root.resolve("processed/2026/11/02/a.csv")).exists();
    }

    @Test
    void recoveryFilesAwayAFileWhoseRunFinished() throws IOException {
        drop("a.csv", file(record(1)));
        store.finishFailure = BankFileFailureCategory.SOURCE_UNAVAILABLE;
        UUID runId = service.importFiles().runs().getFirst().runId();
        assertThat(root.resolve("processing").resolve(runId.toString()).resolve("a.csv")).exists();
        store.finishFailure = null;

        assertThat(service.importFiles().runs()).isEmpty();

        assertThat(root.resolve("processed/2026/11/02/a.csv")).exists();
        assertThat(table.get(runId).status()).isEqualTo(ImportRunStatus.SUCCEEDED);
    }

    @Test
    void aFileInProcessingWithoutARunGoesBackToTheInbox() throws IOException {
        Path stray = Files.createDirectories(root.resolve("processing").resolve(UUID.randomUUID().toString()))
            .resolve("a.csv");
        Files.writeString(stray, file(record(1)));

        ImportInvocation invocation = service.importFiles();

        assertThat(invocation.runs()).singleElement()
            .satisfies(summary -> assertThat(summary.status()).isEqualTo(ImportRunStatus.SUCCEEDED));
    }

    @Test
    void theAttemptCapCountsOnlyThisFilesEarlyStops() throws IOException {
        service = service(1, 2);
        drop("a.csv", file(record(1)));
        store.readFailure = BankFileFailureCategory.TIMEOUT;

        service.importFiles();

        assertThat(root.resolve("failed/2026/11/02/a.csv")).exists();
        assertThat(root.resolve("failed/2026/11/02/a.csv.result.json")).content().contains("TIMEOUT");
    }

    @Test
    void noFailureDetailOrResultHoldsAValueFromTheFile() throws IOException {
        drop("a.csv", file(record(1).replace("11111111-1111-4111-8111-111111111111", "SECRET-CLIENT")));
        service.importFiles();

        try (Stream<Path> files = Files.walk(root)) {
            for (Path result : files.filter(path -> path.toString().endsWith(".result.json")).toList()) {
                assertThat(result).content().doesNotContain("SECRET-CLIENT").doesNotContain("125.50");
            }
        }
        assertThat(table.values()).allSatisfy(run -> assertThat(run.failure().map(ImportFailure::detail).orElse(""))
            .doesNotContain("SECRET-CLIENT"));
    }

    private BankFileImportService service(int maxAttempts, int chunkSize) {
        BankFileProperties properties = new BankFileProperties(BankFileProperties.Store.DIRECTORY, null, null,
            root.toString(), SOURCE, ENTITY, 1_000_000L, 100_000, 4096, 20, chunkSize, maxAttempts);
        return new BankFileImportService(store, lifecycle, processor, runs, lock, new LegalEntityContext(ENTITY),
            properties, new JacksonSanitizedJson(new ObjectMapper()), Clock.fixed(NOW, ZoneOffset.UTC),
            new SimpleMeterRegistry(), com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageCache.none());
    }

    private void drop(String name, String content) throws IOException {
        Files.createDirectories(root.resolve("inbound"));
        Files.writeString(root.resolve("inbound").resolve(name), content);
    }

    private static String record(int id) {
        return RECORD.formatted(id);
    }

    private static String file(String... records) {
        List<String> lines = new ArrayList<>();
        lines.add(BankFileParser.HEADER);
        lines.addAll(List.of(records));
        lines.add("TRAILER," + records.length);
        return String.join("\n", lines) + "\n";
    }

    /**
     * The run table in memory, answering the repository's queries the way their JPQL does. The
     * queries themselves run against PostgreSQL in {@code BankFileImportIT}.
     */
    private static ImportRunRepository inMemoryRuns(Map<UUID, ImportRun> table) {
        ImportRunRepository runs = mock(ImportRunRepository.class);
        when(runs.save(any(ImportRun.class))).thenAnswer(call -> {
            ImportRun run = call.getArgument(0);
            table.put(run.runId(), run);
            return run;
        });
        when(runs.findById(any())).thenAnswer(call -> Optional.ofNullable(table.get(call.<UUID>getArgument(0))));
        when(runs.findByLegalEntityIdAndSourceSystemAndStatus(anyString(), anyString(), any()))
            .thenAnswer(call -> table.values().stream()
                .filter(run -> run.legalEntityId().equals(call.getArgument(0))
                    && run.sourceSystem().equals(call.getArgument(1)) && run.status() == call.getArgument(2))
                .toList());
        when(runs.findImportedFileRuns(anyString(), anyString(), anyString(), any()))
            .thenAnswer(call -> table.values().stream()
                .filter(run -> imported(run) && call.<String>getArgument(2).equals(sha(run))
                    && !run.runId().equals(call.getArgument(3)))
                .sorted(Comparator.comparing(ImportRun::startedAt))
                .map(ImportRun::runId)
                .toList());
        when(runs.existsOtherFileNamed(anyString(), anyString(), anyString(), anyString(), any()))
            .thenAnswer(call -> table.values().stream()
                .anyMatch(run -> imported(run) && call.<String>getArgument(2).equals(name(run))
                    && sha(run) != null && !sha(run).equals(call.getArgument(3))
                    && !run.runId().equals(call.getArgument(4))));
        when(runs.countStoppedAttempts(anyString(), anyString(), anyString(), any()))
            .thenAnswer(call -> table.values().stream()
                .filter(run -> call.<String>getArgument(2).equals(name(run)) && run.failure().isPresent()
                    && run.status() != ImportRunStatus.SKIPPED
                    && (call.getArgument(3) == null || sha(run) == null || sha(run).equals(call.getArgument(3))))
                .count());
        return runs;
    }

    private static boolean imported(ImportRun run) {
        return run.failure().isEmpty()
            && (run.status() == ImportRunStatus.SUCCEEDED || run.status() == ImportRunStatus.PARTIALLY_SUCCESSFUL);
    }

    private static String sha(ImportRun run) {
        return run.file().map(ImportRun.FileDetails::sha256).orElse(null);
    }

    private static String name(ImportRun run) {
        return run.file().map(ImportRun.FileDetails::name).orElse(null);
    }

    /** The local directory store, with a failure that can be switched on per operation. */
    private static final class FaultyStore implements BankFileStore {

        private final BankFileStore delegate;
        BankFileFailureCategory listFailure;
        BankFileFailureCategory claimFailure;
        BankFileFailureCategory readFailure;
        BankFileFailureCategory finishFailure;

        FaultyStore(BankFileStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public List<BankFile> list(int max) {
            fail(listFailure);
            return delegate.list(max);
        }

        @Override
        public BankFile claim(BankFile inbound, UUID runId) {
            fail(claimFailure);
            return delegate.claim(inbound, runId);
        }

        @Override
        public byte[] read(BankFile file, long maxBytes) {
            fail(readFailure);
            return delegate.read(file, maxBytes);
        }

        @Override
        public void finish(BankFile claimed, Destination destination, LocalDate day, byte[] result) {
            fail(finishFailure);
            delegate.finish(claimed, destination, day, result);
        }

        @Override
        public void returnToInbox(BankFile claimed) {
            delegate.returnToInbox(claimed);
        }

        @Override
        public List<ClaimedBankFile> inProcessing() {
            return delegate.inProcessing();
        }

        private static void fail(BankFileFailureCategory category) {
            if (category != null) {
                throw new BankFileSourceException(category, "injected " + Objects.toString(category));
            }
        }
    }
}
