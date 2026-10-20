package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageResult;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * Frozen transaction collection shape: {@code {items, page}} where {@code page} is the nested
 * pagination metadata required by the forward contract, which differs from the flat Account page.
 */
@Schema(description = "Page of transactions with nested pagination metadata")
public record TransactionPageResponse(
    List<TransactionResponse> items,
    TransactionPageMetadata page
) {

    public static TransactionPageResponse from(TransactionPageResult result) {
        List<TransactionResponse> items = result.items().stream()
            .map(TransactionResponse::from)
            .toList();
        return new TransactionPageResponse(
            items,
            new TransactionPageMetadata(
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages(),
                result.hasNext(),
                result.hasPrevious()
            )
        );
    }
}
