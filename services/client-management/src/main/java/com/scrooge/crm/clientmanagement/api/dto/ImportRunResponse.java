package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.importing.ImportFailure;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "One transaction import from core banking",
    requiredProperties = {"runId", "sourceSystem", "status", "startedAt", "processedCount", "acceptedCount", "rejectedCount"})
public record ImportRunResponse(
    @Schema(description = "Unique import run identifier", format = "uuid")
    UUID runId,

    @Schema(description = "The core banking system imported from", example = "CORE_BANKING_SIMULATOR")
    String sourceSystem,

    @Schema(description = "How the run went. FAILED when its first page failed or it rejected every record it read.",
        allowableValues = {"RUNNING", "SUCCEEDED", "PARTIALLY_SUCCESSFUL", "FAILED"})
    String status,

    @Schema(description = "When the run started")
    Instant startedAt,

    @Schema(description = "When the run ended; empty while running", nullable = true)
    Instant completedAt,

    @Schema(description = "Records read from core banking", minimum = "0")
    int processedCount,

    @Schema(description = "Records saved as transactions", minimum = "0")
    int acceptedCount,

    @Schema(description = "Records rejected, each with a reason", minimum = "0")
    int rejectedCount,

    @Schema(description = "Why the run stopped early; empty when it read to its end", nullable = true)
    Failure failure
) {

    @Schema(name = "ImportRunFailure", description = "Why an import run stopped early",
        requiredProperties = {"stage", "category", "pageIndex"})
    public record Failure(
        @Schema(description = "Fetching a page from core banking, or saving it", allowableValues = {"FETCH", "SAVE"})
        String stage,

        @Schema(description = "Failure category", example = "MALFORMED_ENVELOPE")
        String category,

        @Schema(description = "Short detail with no record data: a core banking reason, or exception types and code location", nullable = true)
        String detail,

        @Schema(description = "Zero-based page the run failed on", minimum = "0")
        int pageIndex
    ) {

        static Failure from(ImportFailure failure) {
            return new Failure(failure.stage().name(), failure.category(), failure.detail(), failure.pageIndex());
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
            run.failure().map(Failure::from).orElse(null)
        );
    }
}
