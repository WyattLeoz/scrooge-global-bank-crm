package com.scrooge.crm.clientmanagement.domain.transaction;

import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Public-safe page of transaction history. The requested page index and size are echoed verbatim so
 * the response matches the frozen collection contract even when the requested page is past the end.
 */
public record TransactionPageResult(
    List<BankTransaction> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    boolean hasNext,
    boolean hasPrevious
) {

    public static TransactionPageResult from(Page<BankTransaction> result, int requestedPage, int requestedSize) {
        return new TransactionPageResult(
            result.getContent(),
            requestedPage,
            requestedSize,
            result.getTotalElements(),
            result.getTotalPages(),
            result.hasNext(),
            result.hasPrevious()
        );
    }
}
