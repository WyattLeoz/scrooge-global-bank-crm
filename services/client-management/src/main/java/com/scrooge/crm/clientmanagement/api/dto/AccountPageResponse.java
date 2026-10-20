package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * Frozen flat Account page. Unlike the nested Client {@code PageMetadata} shape, the Account list
 * returns {@code {items, page, size, totalElements, totalPages}} inline; this difference is
 * preserved for compatibility with the canonical Account contract.
 */
@Schema(description = "Flat account page")
public record AccountPageResponse(
    List<AccountResponse> items,
    int page,
    int size,
    long totalElements,
    int totalPages
) {
}
