package com.scrooge.crm.clientrequest.domain.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.context.ClientRecords.Transaction;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransactionInsightsTest {

    static final Instant NOW = Instant.parse("2026-10-22T04:00:00Z");
    static final UUID CHECKING = UUID.randomUUID();
    static final UUID SAVINGS = UUID.randomUUID();

    static Transaction tx(UUID account, String type, String amount, String status, Instant at) {
        return new Transaction(UUID.randomUUID(), account, type, new BigDecimal(amount), "SGD", at, status, "B-" + amount);
    }

    @Test
    void readsAmountsTheWayClientsWriteThem() {
        assertThat(TransactionInsights.amountsMentioned(
            "I was charged S$89.90 twice, then SGD 1,234.50, plus $320 and a 2450.00 withdrawal I don't know."))
            .containsExactly(new BigDecimal("89.90"), new BigDecimal("1234.50"), new BigDecimal("320.00"), new BigDecimal("2450.00"));
    }

    @Test
    void datesTimesAndPlainNumbersAreNotAmounts() {
        assertThat(TransactionInsights.amountsMentioned("On 12.09.2026 at 19:42, card ending 1234, ref 5566 and version 1.2.3"))
            .isEmpty();
        assertThat(TransactionInsights.amountsMentioned(null)).isEmpty();
    }

    @Test
    void findsTheDuplicateChargeTheClientMentioned() {
        Instant at = Instant.parse("2026-10-12T11:42:00Z");
        Transaction first = tx(CHECKING, "WITHDRAWAL", "89.90", "COMPLETED", at);
        Transaction second = tx(CHECKING, "WITHDRAWAL", "89.90", "COMPLETED", at.plusSeconds(60));

        List<Observation> found = TransactionInsights.observe(List.of(second, first), Set.of(new BigDecimal("89.90")), NOW);

        assertThat(found).extracting(Observation::kind)
            .containsExactly(Observation.Kind.AMOUNT_MENTIONED, Observation.Kind.POSSIBLE_DUPLICATE);
        assertThat(found.get(1).summary()).isEqualTo("S$89.90 was charged twice, 1 minute apart, on 12 Oct 2026");
        assertThat(found.get(1).transactionIds()).containsExactly(first.transactionId(), second.transactionId());
    }

    @Test
    void sameAmountOnAnotherAccountOrHoursApartIsNotADuplicate() {
        Instant at = Instant.parse("2026-10-12T11:42:00Z");
        List<Transaction> transactions = List.of(
            tx(CHECKING, "WITHDRAWAL", "12.00", "COMPLETED", at),
            tx(SAVINGS, "WITHDRAWAL", "12.00", "COMPLETED", at.plusSeconds(30)),
            tx(CHECKING, "WITHDRAWAL", "12.00", "COMPLETED", at.plusSeconds(3 * 3600)),
            tx(CHECKING, "DEPOSIT", "1500.00", "COMPLETED", at),
            tx(SAVINGS, "WITHDRAWAL", "1500.00", "COMPLETED", at));

        assertThat(TransactionInsights.observe(transactions, Set.of(), NOW)).isEmpty();
    }

    @Test
    void findsAFailedPaymentThatWasChargedAnyway() {
        Instant at = Instant.parse("2026-10-18T04:05:00Z");
        List<Observation> found = TransactionInsights.observe(List.of(
            tx(CHECKING, "WITHDRAWAL", "156.40", "FAILED", at),
            tx(CHECKING, "WITHDRAWAL", "156.40", "COMPLETED", at.plusSeconds(60))), Set.of(), NOW);

        assertThat(found).singleElement().satisfies(o -> {
            assertThat(o.kind()).isEqualTo(Observation.Kind.FAILED_THEN_CHARGED);
            assertThat(o.summary()).contains("S$156.40", "failed", "1 minute later");
        });
    }

    @Test
    void flagsOnlyPaymentsPendingLongerThanFiveDays() {
        List<Observation> found = TransactionInsights.observe(List.of(
            tx(CHECKING, "WITHDRAWAL", "320.00", "PENDING", NOW.minusSeconds(8 * 86400)),
            tx(CHECKING, "WITHDRAWAL", "18.50", "PENDING", NOW.minusSeconds(86400))), Set.of(), NOW);

        assertThat(found).singleElement().satisfies(o -> {
            assertThat(o.kind()).isEqualTo(Observation.Kind.LONG_PENDING);
            assertThat(o.summary()).startsWith("S$320.00 has been pending for 8 days");
        });
    }

    @Test
    void anAmountWithNoMatchingTransactionIsNotReported() {
        assertThat(TransactionInsights.observe(List.of(tx(CHECKING, "WITHDRAWAL", "5.00", "COMPLETED", NOW)),
            Set.of(new BigDecimal("99.99")), NOW)).isEmpty();
    }
}
