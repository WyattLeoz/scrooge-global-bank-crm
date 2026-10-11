package com.scrooge.crm.meetingcopilot.domain.transaction;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Turns a client's raw transactions into bounded meeting context: each transaction, plus one summary
 * line. Pure and deterministic - every number in the summary is a count or a sum of rows that were
 * actually returned, so the model is handed facts to cite instead of arithmetic to guess at (source
 * spec: "1-2 simple relevant insights"). Only COMPLETED transactions move the totals; pending and
 * failed ones are counted separately so nothing is silently dropped or double-counted.
 */
public final class TransactionInsightPolicy {

    public List<ContextCandidate> candidates(List<TransactionSummary> rows, Instant since) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<ContextCandidate> candidates = new ArrayList<>(rows.size() + 1);
        rows.forEach(row -> candidates.add(row.toCandidate()));
        candidates.add(summary(rows, since));
        return List.copyOf(candidates);
    }

    private static ContextCandidate summary(List<TransactionSummary> rows, Instant since) {
        List<TransactionSummary> completed = rows.stream().filter(row -> row.status() == TransactionStatus.COMPLETED).toList();
        List<TransactionSummary> deposits = completed.stream().filter(row -> row.type() == TransactionType.DEPOSIT).toList();
        List<TransactionSummary> withdrawals = completed.stream().filter(row -> row.type() == TransactionType.WITHDRAWAL).toList();
        long pending = rows.stream().filter(row -> row.status() == TransactionStatus.PENDING).count();
        long failed = rows.stream().filter(row -> row.status() == TransactionStatus.FAILED).count();
        Optional<TransactionSummary> largest = completed.stream().max(Comparator.comparing(TransactionSummary::amount));
        Instant latest = rows.stream().map(TransactionSummary::occurredAt).max(Comparator.naturalOrder()).orElseThrow();

        StringBuilder text = new StringBuilder("Transaction summary since ")
                .append(LocalDate.ofInstant(since, ZoneOffset.UTC)).append(" (").append(rows.size())
                .append(" recorded; the source gives no currency): ")
                .append(deposits.size()).append(" completed deposit(s) totalling ").append(total(deposits))
                .append(", ").append(withdrawals.size()).append(" completed withdrawal(s) totalling ").append(total(withdrawals));
        largest.ifPresent(row -> text.append(", largest completed transaction ").append(row.amount().toPlainString())
                .append(" (").append(row.type() == TransactionType.DEPOSIT ? "deposit" : "withdrawal").append(")"));
        text.append(", ").append(pending).append(" pending, ").append(failed).append(" failed.");

        return new ContextCandidate(SourceKind.BANK_TRANSACTION_SUMMARY,
                "summary/" + LocalDate.ofInstant(since, ZoneOffset.UTC), latest, text.toString(), "Transaction summary", null);
    }

    private static String total(List<TransactionSummary> rows) {
        return rows.stream().map(TransactionSummary::amount).reduce(BigDecimal.ZERO, BigDecimal::add).toPlainString();
    }
}
