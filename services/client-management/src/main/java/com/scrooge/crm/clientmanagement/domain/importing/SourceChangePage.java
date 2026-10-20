package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;
import java.util.List;

/**
 * One validated page of the core-banking change stream. {@code transactions} holds only records that
 * passed every field check; {@code rejections} holds sanitized evidence for records that did not.
 * {@code nextCursor} is an opaque source value and is never derived from a timestamp or identifier.
 */
public record SourceChangePage(
    List<SourceTransaction> transactions,
    List<SourceRecordRejection> rejections,
    String nextCursor,
    boolean hasMore
) {

    public SourceChangePage {
        transactions = List.copyOf(transactions == null ? List.of() : transactions);
        rejections = List.copyOf(rejections == null ? List.of() : rejections);
    }
}
