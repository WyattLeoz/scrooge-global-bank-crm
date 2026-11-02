package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.importing.ImportFailure;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "One transaction import: one bank file, or one pull from the core banking change stream",
    requiredProperties = {"runId", "sourceSystem", "status", "startedAt", "processedCount", "acceptedCount", "rejectedCount"})
public record ImportRunResponse(
    @Schema(description = "Unique import run identifier", format = "uuid")
    UUID runId,

    @Schema(description = "The core banking system imported from", example = "CORE_BANKING_SIMULATOR")
    String sourceSystem,

    @Schema(description = "How the run went. FAILED when it could use nothing it read: the file failed its checks, "
        + "its first page or chunk failed, or it rejected every record. SKIPPED when the file is identical to one "
        + "already imported; nothing was written.",
        allowableValues = {"RUNNING", "SUCCEEDED", "PARTIALLY_SUCCESSFUL", "FAILED", "SKIPPED"})
    String status,

    @Schema(description = "When the run started")
    Instant startedAt,

    @Schema(description = "When the run ended; empty while running", nullable = true)
    Instant completedAt,

    @Schema(description = "Records read: data lines of the file, or records from core banking", minimum = "0")
    int processedCount,

    @Schema(description = "Records saved as transactions", minimum = "0")
    int acceptedCount,

    @Schema(description = "Records rejected, each with a reason", minimum = "0")
    int rejectedCount,

    @Schema(description = "The bank file this run imported; empty for a change-stream run, or when the file store could not be listed", nullable = true)
    File file,

    @Schema(description = "Why the run stopped early, or why a file was skipped; empty when it read to its end", nullable = true)
    Failure failure
) {

    @Schema(name = "ImportRunFile", description = "A bank transaction file as its import run recorded it",
        requiredProperties = {"name", "sizeBytes"})
    public record File(
        @Schema(description = "The file's name as the bank gave it", example = "transactions_2026-11-02T0900.csv")
        String name,

        @Schema(description = "Size in bytes, from the file store's listing", minimum = "0")
        long sizeBytes,

        @Schema(description = "SHA-256 of the content, in lowercase hex; empty until the file was read", nullable = true,
            pattern = "^[0-9a-f]{64}$")
        String sha256,

        @Schema(description = "What the content was recognised as; empty until the file was read", nullable = true,
            allowableValues = {"CSV_V1", "XLSX", "XML", "JSON", "BINARY", "TEXT", "EMPTY"})
        String format,

        @Schema(description = "The record count the file's trailer declared; empty when it has no valid trailer",
            nullable = true, minimum = "0")
        Integer expectedRecordCount
    ) {

        static File from(ImportRun.FileDetails file) {
            return new File(file.name(), file.sizeBytes() == null ? 0 : file.sizeBytes(), file.sha256(),
                file.format(), file.expectedRecordCount());
        }
    }

    @Schema(name = "ImportRunFailure", description = "Why an import run stopped early, or why a file was skipped",
        requiredProperties = {"stage", "category"})
    public record Failure(
        @Schema(description = "Reading (a page from core banking, or the file), checking the file, or saving",
            allowableValues = {"FETCH", "VALIDATE", "SAVE"})
        String stage,

        @Schema(description = "Failure category", example = "RECORD_COUNT_MISMATCH")
        String category,

        @Schema(description = "Short detail with no record data: a reason, counts, or exception types and code location", nullable = true)
        String detail,

        @Schema(description = "Zero-based change-stream page the run failed on; empty for a bank file run", nullable = true, minimum = "0")
        Integer pageIndex,

        @Schema(description = "The bank file line that made the file fail, the header being line 1; empty when no one line did",
            nullable = true, minimum = "1")
        Integer lineNumber
    ) {

        static Failure from(ImportFailure failure) {
            return new Failure(failure.stage().name(), failure.category(), failure.detail(), failure.pageIndex(),
                failure.lineNumber());
        }
    }

    public static ImportRunResponse from(ImportRun run) {
        return new ImportRunResponse(
            run.runId(),
            run.sourceSystem(),
            run.status().name(),
            run.startedAt(),
            run.completedAt(),
            run.processedCount(),
            run.acceptedCount(),
            run.rejectedCount(),
            run.file().map(File::from).orElse(null),
            run.failure().map(Failure::from).orElse(null)
        );
    }
}
