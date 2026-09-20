package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;

@Schema(description = "Stable zero-based pagination metadata")
public record PageMetadata(
    @Schema(description = "Current page index (0-based)", example = "0", minimum = "0")
    int page,

    @Schema(description = "Page size", example = "20", minimum = "1")
    int size,

    @Schema(description = "Total number of elements matching the query", example = "37", minimum = "0")
    long totalElements,

    @Schema(description = "Total number of pages", example = "2", minimum = "0")
    int totalPages,

    @Schema(description = "Whether there is a next page", example = "true")
    boolean hasNext,

    @Schema(description = "Whether there is a previous page", example = "false")
    boolean hasPrevious
) {

    public static PageMetadata from(Page<?> page) {
        return new PageMetadata(
            page.getNumber(),
            page.getSize(),
            page.getTotalElements(),
            page.getTotalPages(),
            page.hasNext(),
            page.hasPrevious()
        );
    }
}
