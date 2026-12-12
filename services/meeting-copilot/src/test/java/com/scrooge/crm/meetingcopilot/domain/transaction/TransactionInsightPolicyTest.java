package com.scrooge.crm.meetingcopilot.domain.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pure policy: no Spring, no clock, every number traceable to the rows it was given. */
class TransactionInsightPolicyTest {

    private static final Instant SINCE = Instant.parse("2026-07-07T00:00:00Z");
    private final TransactionInsightPolicy policy = new TransactionInsightPolicy();

    private static TransactionSummary row(TransactionType type, String amount, TransactionStatus status, String at) {
        return new TransactionSummary(UUID.randomUUID(), type, new BigDecimal(amount), status, Instant.parse(at));
    }

    @Test
    void noTransactionsProduceNoContextSoNothingIsImpliedAboutAnEmptyAccount() {
        assertThat(policy.candidates(List.of(), SINCE)).isEmpty();
    }

    @Test
    void eachTransactionIsItsOwnCitableItemAndOneSummaryFollows() {
        List<ContextCandidate> candidates = policy.candidates(List.of(
                row(TransactionType.DEPOSIT, "1000.00", TransactionStatus.COMPLETED, "2026-09-13T09:00:00Z"),
                row(TransactionType.DEPOSIT, "200.00", TransactionStatus.COMPLETED, "2026-09-14T09:00:00Z"),
                row(TransactionType.WITHDRAWAL, "120.50", TransactionStatus.COMPLETED, "2026-09-15T09:00:00Z"),
                row(TransactionType.DEPOSIT, "250.00", TransactionStatus.PENDING, "2026-09-16T09:00:00Z"),
                row(TransactionType.WITHDRAWAL, "75.00", TransactionStatus.FAILED, "2026-09-17T09:00:00Z")), SINCE);

        assertThat(candidates).hasSize(6).allSatisfy(c -> assertThat(c.sourceKind()).isEqualTo(SourceKind.BANK_TRANSACTION_SUMMARY));
        ContextCandidate summary = candidates.get(5);
        assertThat(summary.sourceRef()).isEqualTo("summary/2026-07-07");
        assertThat(summary.occurredAt()).isEqualTo(Instant.parse("2026-09-17T09:00:00Z"));
        // Pending and failed rows never move the totals; they are counted so nothing is silently dropped.
        assertThat(summary.content()).isEqualTo("Transaction summary since 2026-07-07 (5 recorded; the source gives no currency): "
                + "2 completed deposit(s) totalling 1200.00, 1 completed withdrawal(s) totalling 120.50, "
                + "largest completed transaction 1000.00 (deposit), 1 pending, 1 failed.");
    }

    @Test
    void aTransactionStatesNoCurrencyBecauseTheSourceGivesNone() {
        TransactionSummary deposit = row(TransactionType.DEPOSIT, "1000.00", TransactionStatus.COMPLETED, "2026-09-13T09:00:00Z");

        String content = deposit.toCandidate().content();

        assertThat(content).startsWith("Deposit of 1000.00 on 2026-09-13 09:00 UTC, status completed (ref ")
                .doesNotContain("SGD", "USD", "$");
        assertThat(deposit.toCandidate().sourceRef()).isEqualTo(deposit.transactionId().toString());
    }

    @Test
    void twoOtherwiseIdenticalTransactionsStayDistinctBecauseContextIsDeduplicatedByContent() {
        TransactionSummary a = row(TransactionType.DEPOSIT, "50.00", TransactionStatus.COMPLETED, "2026-09-13T09:00:00Z");
        TransactionSummary b = row(TransactionType.DEPOSIT, "50.00", TransactionStatus.COMPLETED, "2026-09-13T09:00:00Z");

        assertThat(a.toCandidate().content()).isNotEqualTo(b.toCandidate().content());
    }
}
