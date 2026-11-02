package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.importing.ImportRejection;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "A record an import run could not accept, and why. A bank file's rejections are listed by line.",
    requiredProperties = {"rejectionId", "reasonCode", "occurredAt"})
public record ImportRejectionResponse(
    @Schema(description = "Unique rejection identifier", format = "uuid")
    UUID rejectionId,

    @Schema(description = "The record's key in core banking, when it could be read", nullable = true, example = "SIM-3-118")
    String sourceRecordKey,

    @Schema(description = "Why it was rejected", example = "INVALID_MONEY")
    String reasonCode,

    @Schema(description = "More about the reason, with no record values", nullable = true)
    String reasonDetail,

    @Schema(description = "When it was rejected")
    Instant occurredAt,

    @Schema(description = "The bank file line it was on, the header being line 1; empty for a change-stream record",
        nullable = true, minimum = "1")
    Integer lineNumber,

    @Schema(description = "The file column at fault, a name and never a value; empty when no one column is",
        nullable = true, example = "amount")
    String fieldName
) {

    public static ImportRejectionResponse from(ImportRejection rejection) {
        return new ImportRejectionResponse(rejection.rejectionId(), rejection.sourceRecordKey(),
            rejection.reasonCode(), rejection.reasonDetail(), rejection.occurredAt(), rejection.lineNumber(),
            rejection.fieldName());
    }
}
