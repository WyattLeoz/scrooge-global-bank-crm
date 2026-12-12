package com.scrooge.crm.meetingcopilot.domain.transaction;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;

/**
 * One bank transaction exactly as far as the transaction service describes it: type, amount, status
 * and time. There is no currency and no free-text description in that contract, so none is carried -
 * inventing either would be fabricating evidence in a feature whose point is traceable context.
 */
public record TransactionSummary(
        UUID transactionId, TransactionType type, BigDecimal amount, TransactionStatus status, Instant occurredAt) {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    public TransactionSummary {
        Objects.requireNonNull(transactionId, "transactionId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }

    /**
     * Renders this transaction as gatherable context. The short reference keeps two otherwise identical
     * transactions distinct (context is de-duplicated by content) and lets an Agent find the record.
     */
    public ContextCandidate toCandidate() {
        String kind = type == TransactionType.DEPOSIT ? "Deposit" : "Withdrawal";
        String content = "%s of %s on %s, status %s (ref %s)".formatted(
                kind, amount.toPlainString(), WHEN.format(occurredAt), status.name().toLowerCase(java.util.Locale.ROOT),
                transactionId.toString().substring(0, 8));
        return new ContextCandidate(SourceKind.BANK_TRANSACTION_SUMMARY, transactionId.toString(), occurredAt, content,
                "Transaction", null);
    }
}
