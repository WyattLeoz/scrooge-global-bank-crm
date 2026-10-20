package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** Nested pagination metadata for a transaction collection, matching the frozen forward contract. */
@Schema(description = "Transaction collection pagination metadata")
public record TransactionPageMetadata(
    @Schema(description = "Zero-based page index", minimum = "0")
    int page,

    @Schema(description = "Page size", minimum = "1")
    int size,

    @Schema(description = "Total number of elements matching the query", format = "int64", minimum = "0")
    long totalElements,

    @Schema(description = "Total number of pages", minimum = "0")
    int totalPages,

    @Schema(description = "Whether there is a next page")
    boolean hasNext,

    @Schema(description = "Whether there is a previous page")
    boolean hasPrevious
) {
}
