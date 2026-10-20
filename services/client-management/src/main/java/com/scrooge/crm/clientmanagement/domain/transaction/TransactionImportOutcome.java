package com.scrooge.crm.clientmanagement.domain.transaction;

import java.util.UUID;

/**
 * Result of applying one source transaction. {@code ACCEPTED} covers inserts and updates;
 * {@code REPLAYED} is an identical-source no-op; {@code REJECTED} carries a stable reason.
 */
public sealed interface TransactionImportOutcome {

    record Accepted(UUID transactionId, boolean created) implements TransactionImportOutcome {
    }

    record Replayed(UUID transactionId) implements TransactionImportOutcome {
    }

    record Rejected(TransactionRejectionReason reason, String detail) implements TransactionImportOutcome {
    }
}
