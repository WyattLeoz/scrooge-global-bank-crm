package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.shared.SanitizedJson;
import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionImportOutcome;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionImportService;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Commits exactly one page of the core-banking change stream atomically. Accepted upserts, sanitized
 * rejection evidence, page counts, the {@code TransactionsImported} business-event intent, and the
 * advanced {@code nextCursor} all commit in a single transaction, so a crash before commit replays
 * the same page safely and a commit never advances a cursor without durable page evidence.
 *
 * <p>
 * The source checkpoint is row-locked for the duration of the transaction. Before writing anything,
 * the locked checkpoint's committed cursor is compared with the cursor the page was requested with;
 * a mismatch means another run already advanced it, and the page aborts without writing so only one
 * run ever advances a source checkpoint.
 *
 * <p>
 * A bank file is committed the same way in chunks of its lines through {@link #commitChunk}, without
 * the checkpoint: a file has no cursor, and the import lock keeps a second run off it instead. Its
 * lines are applied in file order, so a later line of the same transaction updates an earlier one,
 * and every rejection keeps its line number and, when known, the field that failed.
 */
@Service
public class ImportPageProcessor {

    private static final String TRANSACTIONS_IMPORTED = "TransactionsImported";
    private static final String AGGREGATE_TYPE = "ImportRun";

    private final ImportRunRepository runs;
    private final ImportCheckpointRepository checkpoints;
    private final ImportCheckpointStore checkpointStore;
    private final ImportRejectionRepository rejections;
    private final BusinessEventOutboxRepository businessEvents;
    private final TransactionImportService importService;
    private final LegalEntityContext legalEntity;
    private final Clock clock;
    private final SanitizedJson json;

    public ImportPageProcessor(
        ImportRunRepository runs,
        ImportCheckpointRepository checkpoints,
        ImportCheckpointStore checkpointStore,
        ImportRejectionRepository rejections,
        BusinessEventOutboxRepository businessEvents,
        TransactionImportService importService,
        LegalEntityContext legalEntity,
        Clock clock,
        SanitizedJson json
    ) {
        this.runs = runs;
        this.checkpoints = checkpoints;
        this.checkpointStore = checkpointStore;
        this.rejections = rejections;
        this.businessEvents = businessEvents;
        this.importService = importService;
        this.legalEntity = legalEntity;
        this.clock = clock;
        this.json = json;
    }

    /**
     * Applies and commits one page. {@code expectedCursor} is the opaque cursor this page was
     * requested with ({@code null} for the first page).
     */
    @Transactional
    public PageCommit commitPage(UUID runId, String expectedCursor, SourceChangePage page, int pageIndex) {
        ImportRun run = runs.findById(runId)
            .orElseThrow(() -> new IllegalStateException("import run is not known"));

        ImportCheckpoint checkpoint = checkpointStore.acquire(run.sourceSystem(), legalEntity.id());
        if (!java.util.Objects.equals(checkpoint.committedCursor(), expectedCursor)) {
            throw new ConcurrentImportException(
                "another import run already advanced the source checkpoint");
        }

        int processed = 0;
        int accepted = 0;
        int rejected = 0;
        Set<String> rejectionCategories = new LinkedHashSet<>();

        for (SourceTransaction source : page.transactions()) {
            processed++;
            TransactionImportOutcome outcome = importService.apply(source);
            if (outcome instanceof TransactionImportOutcome.Accepted) {
                accepted++;
            } else if (outcome instanceof TransactionImportOutcome.Rejected rejection) {
                rejected++;
                rejectionCategories.add(rejection.reason().name());
                rejections.save(new ImportRejection(runId, run.sourceSystem(), legalEntity.id(),
                    source.bankTransactionId(), rejection.reason().name(), rejection.detail(), null,
                    clock.instant()));
            }
        }
        for (SourceRecordRejection sourceRejection : page.rejections()) {
            processed++;
            rejected++;
            rejectionCategories.add(sourceRejection.reason().name());
            rejections.save(new ImportRejection(runId, run.sourceSystem(), legalEntity.id(),
                sourceRejection.sourceRecordKey(), sourceRejection.reason().name(),
                sourceRejection.sanitizedDetail(), null, sourceRejection.fieldName(), clock.instant()));
        }

        run.recordPage(processed, accepted, rejected, page.nextCursor());
        runs.save(run);

        checkpoint.advance(page.nextCursor(), runId, clock.instant());
        checkpoints.save(checkpoint);

        recordImported(run, pageIndex, processed, accepted, rejected, page.hasMore());

        return new PageCommit(processed, accepted, rejected, page.nextCursor(), Set.copyOf(rejectionCategories));
    }

    /**
     * Applies and commits one chunk of a bank file's lines, in file order. {@code chunkIndex} is
     * zero-based and keys the chunk's {@code TransactionsImported} event; {@code hasMore} says whether
     * further chunks of the same file follow.
     */
    @Transactional
    public ChunkCommit commitChunk(UUID runId, List<SourceLine> chunk, int chunkIndex, boolean hasMore) {
        ImportRun run = runs.findById(runId)
            .orElseThrow(() -> new IllegalStateException("import run is not known"));

        int processed = 0;
        int accepted = 0;
        List<RejectedLine> rejectedLines = new ArrayList<>();
        for (SourceLine line : chunk) {
            processed++;
            switch (line) {
                case SourceLine.Transaction transaction -> {
                    TransactionImportOutcome outcome = importService.apply(transaction.transaction());
                    if (outcome instanceof TransactionImportOutcome.Accepted) {
                        accepted++;
                    } else if (outcome instanceof TransactionImportOutcome.Rejected rejection) {
                        String field = fieldOf(rejection.reason());
                        rejections.save(new ImportRejection(runId, run.sourceSystem(), legalEntity.id(),
                            transaction.transaction().bankTransactionId(), rejection.reason().name(),
                            rejection.detail(), line.lineNumber(), field, clock.instant()));
                        rejectedLines.add(new RejectedLine(line.lineNumber(), field, rejection.reason().name()));
                    }
                }
                case SourceLine.Rejected rejected -> {
                    SourceRecordRejection rejection = rejected.rejection();
                    rejections.save(new ImportRejection(runId, run.sourceSystem(), legalEntity.id(),
                        rejection.sourceRecordKey(), rejection.reason().name(), rejection.sanitizedDetail(),
                        line.lineNumber(), rejection.fieldName(), clock.instant()));
                    rejectedLines.add(new RejectedLine(line.lineNumber(), rejection.fieldName(),
                        rejection.reason().name()));
                }
            }
        }

        run.recordChunk(processed, accepted, rejectedLines.size());
        runs.save(run);
        recordImported(run, chunkIndex, processed, accepted, rejectedLines.size(), hasMore);
        return new ChunkCommit(processed, accepted, rejectedLines.size(), List.copyOf(rejectedLines));
    }

    private void recordImported(ImportRun run, int index, int processed, int accepted, int rejected,
        boolean hasMore) {
        Instant committedAt = clock.instant();
        businessEvents.save(new BusinessEventOutbox(
            TRANSACTIONS_IMPORTED, AGGREGATE_TYPE, run.runId(), legalEntity.id(),
            json.write(new TransactionsImportedPayload(run.runId(), run.sourceSystem(), run.legalEntityId(),
                index, processed, accepted, rejected, run.startedAt(), committedAt, hasMore)),
            "transactions-imported:" + run.runId() + ":" + index, committedAt));
    }

    /**
     * The bank file column a stored-record rejection is about, so an Admin knows where to look; null
     * when no single column is at fault.
     */
    static String fieldOf(TransactionRejectionReason reason) {
        return switch (reason) {
            case UNKNOWN_CLIENT -> SourceRecordValidator.CLIENT_ID;
            case UNKNOWN_ACCOUNT, CLIENT_ACCOUNT_MISMATCH, ACCOUNT_DELETED -> SourceRecordValidator.ACCOUNT_ID;
            case LEGAL_ENTITY_MISMATCH -> SourceRecordValidator.LEGAL_ENTITY_ID;
            case INVALID_MONEY -> SourceRecordValidator.AMOUNT;
            case INVALID_CURRENCY, CURRENCY_MISMATCH -> SourceRecordValidator.CURRENCY;
            case STALE_SOURCE_CHANGE -> SourceRecordValidator.SOURCE_UPDATED_AT;
            default -> null;
        };
    }

    /**
     * Metadata-only event body: run identity, counts, legal-entity context, cursor, and timing. It
     * never carries a transaction payload, amount, currency, or description.
     */
    private record TransactionsImportedPayload(UUID runId, String sourceSystem, String legalEntityId,
        int pageIndex, int processedCount, int acceptedCount, int rejectedCount, Instant startedAt,
        Instant pageCommittedAt, boolean hasMore) { }

    /** One committed bank file chunk: its counts, and each rejected line with its field and reason. */
    public record ChunkCommit(int processed, int accepted, int rejected, List<RejectedLine> rejectedLines) {
    }

    /** A rejected bank file line: its number, the field at fault when known, and the reason. */
    public record RejectedLine(int lineNumber, String fieldName, String reason) {
    }

    public record PageCommit(int processed, int accepted, int rejected, String committedCursor,
        Set<String> rejectionCategories) {
        public PageCommit(int processed, int accepted, int rejected, String committedCursor) {
            this(processed, accepted, rejected, committedCursor, Set.of());
        }
    }
}
