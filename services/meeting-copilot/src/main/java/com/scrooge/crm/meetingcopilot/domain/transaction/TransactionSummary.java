package com.scrooge.crm.meetingcopilot.domain.transaction;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A read-only bank transaction, already summarised for meeting preparation -
 * never the raw ledger entry. Converting raw transactions into this shape is
 * this service's own concern (Phase 0 decision 5), not the bank's.
 */
public record TransactionSummary(
        UUID transactionId, TransactionDirection direction, BigDecimal amount,
        String currency, Instant occurredAt, String description) {

    public TransactionSummary {
        Objects.requireNonNull(transactionId, "transactionId");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(description, "description");
    }

    /** Renders this summary as gatherable context, ready for {@code ContextSelectionPolicy}. */
    public ContextCandidate toCandidate() {
        String content = "%s %s %s: %s".formatted(direction, amount, currency, description);
        return new ContextCandidate(SourceKind.BANK_TRANSACTION_SUMMARY, transactionId.toString(), occurredAt, content);
    }
}
