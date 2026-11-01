package com.scrooge.crm.clientrequest.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class RepeatCasesTest {

    private static final Instant NOW = Instant.parse("2026-11-04T02:00:00Z");

    @Test
    void aSecondDisputeAboutTheSameTransactionIsARepeatOfTheFirst() {
        RequestCase first = dispute("CASE-2026-1", NOW.minus(Duration.ofDays(2)), "Card charged twice",
            "I was charged SGD 1,250.00 twice at Harbour Electronics, transaction 88412093.");
        RequestCase second = dispute("CASE-2026-2", NOW, "Still waiting about the double charge",
            "Following up: transaction 88412093 is still on my statement.");

        var found = RepeatCases.find(second, List.of(first, second), Set.of()).orElseThrow();

        assertThat(found.original()).isSameAs(first);
        assertThat(found.reasons()).containsExactly(
            "Same client and category, and both still open",
            "Opened 2 days after CASE-2026-1",
            "Both mention 88412093");
    }

    @Test
    void theSameSubjectOrMostlyTheSameWordsAlsoCount() {
        RequestCase first = dispute("CASE-2026-1", NOW.minus(Duration.ofHours(3)), "Card charged twice",
            "Harbour Electronics charged my card twice for one purchase of headphones.");
        RequestCase sameSubject = dispute("CASE-2026-2", NOW, "Re: Card charged twice", "Any news?");
        RequestCase sameWords = dispute("CASE-2026-3", NOW, "Double payment",
            "Harbour Electronics took payment twice for my headphones purchase.");

        assertThat(RepeatCases.find(sameSubject, List.of(first), Set.of()).orElseThrow().reasons())
            .startsWith("Same client and category, and both still open", "Opened the same day", "Same email subject");
        assertThat(RepeatCases.find(sameWords, List.of(first), Set.of()).orElseThrow().reasons())
            .contains("Similar wording: harbour, electronics, twice, headphones");
    }

    @Test
    void theClosestEarlierCaseIsSuggested() {
        RequestCase older = dispute("CASE-2026-1", NOW.minus(Duration.ofDays(10)), "Card charged twice", "Transaction 88412093");
        RequestCase closer = dispute("CASE-2026-2", NOW.minus(Duration.ofDays(1)), "Card charged twice", "Transaction 88412093");
        RequestCase latest = dispute("CASE-2026-3", NOW, "Card charged twice", "Transaction 88412093");

        assertThat(RepeatCases.find(latest, List.of(older, closer), Set.of()).orElseThrow().original()).isSameAs(closer);
        assertThat(RepeatCases.find(latest, List.of(older, closer), Set.of(closer.id())).orElseThrow().original()).isSameAs(older);
    }

    @Test
    void nothingIsSuggestedWithoutSomethingInCommonOrOutsideTheRules() {
        RequestCase first = dispute("CASE-2026-1", NOW.minus(Duration.ofDays(2)), "Card charged twice", "Transaction 88412093 in 2026");
        RequestCase unrelated = dispute("CASE-2026-2", NOW, "Unknown merchant", "A charge from a shop I never visited, in 2026");
        RequestCase later = dispute("CASE-2026-3", NOW.minus(Duration.ofDays(5)), "Card charged twice", "Transaction 88412093");
        RequestCase tooOld = dispute("CASE-2026-4", NOW.minus(Duration.ofDays(31)), "Card charged twice", "Transaction 88412093");
        RequestCase repeat = dispute("CASE-2026-5", NOW, "Card charged twice", "Transaction 88412093");
        RequestCase closed = dispute("CASE-2026-6", NOW.minus(Duration.ofDays(1)), "Card charged twice", "Transaction 88412093");
        closed.moveTo(CaseStatus.REJECTED, NOW);
        RequestCase otherClient = RequestCase.fromEmail("CASE-2026-7", "Tan Wei Ming", "CLI-2", "wei@example.com", "Card charged twice",
            "Transaction 88412093", "gm-7", "t-7", NOW, new Classification(RequestCategory.TRANSACTION_DISPUTE, 0.9, "", "m", false),
            UUID.randomUUID(), NOW.minus(Duration.ofDays(1)));
        ReflectionTestUtils.setField(otherClient, "id", UUID.randomUUID());

        // A year is not a reference, and these share nothing else.
        assertThat(RepeatCases.find(unrelated, List.of(first), Set.of())).isEmpty();
        // Only earlier cases, open, within 30 days, for the same client.
        assertThat(RepeatCases.find(later, List.of(repeat), Set.of())).isEmpty();
        assertThat(RepeatCases.find(repeat, List.of(tooOld, closed, otherClient), Set.of())).isEmpty();
        // A closed case is not offered a merge.
        assertThat(RepeatCases.find(closed, List.of(later), Set.of())).isEmpty();
    }

    private static RequestCase dispute(String number, Instant openedAt, String subject, String body) {
        RequestCase c = RequestCase.fromEmail(number, "Lim Mei Ling", "CLI-1", "mei@example.com", subject, body, "gm-" + number,
            "t-" + number, openedAt, new Classification(RequestCategory.TRANSACTION_DISPUTE, 0.9, "", "m", false), UUID.randomUUID(),
            openedAt);
        ReflectionTestUtils.setField(c, "id", UUID.randomUUID());
        return c;
    }
}
