package com.scrooge.crm.clientrequest.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class SimilarCasesTest {

    private static final Instant NOW = Instant.parse("2026-11-04T02:00:00Z");

    @Test
    void completedAndRejectedAreCountedAndCompletedOnesGiveTheTypicalTime() {
        RequestCase current = dispute("CASE-2026-9", NOW, "Charged twice at Lazada");
        var a = closed(dispute("CASE-2026-1", NOW.minus(Duration.ofDays(40)), "Refund"), CaseStatus.COMPLETED, Duration.ofHours(20));
        var b = closed(dispute("CASE-2026-2", NOW.minus(Duration.ofDays(30)), "Refund"), CaseStatus.COMPLETED, Duration.ofHours(60));
        var c = closed(dispute("CASE-2026-3", NOW.minus(Duration.ofDays(20)), "Refund"), CaseStatus.REJECTED, Duration.ofHours(5));
        var enquiry = closed(RequestCase.open("CASE-2026-4", RequestCategory.GENERAL_ENQUIRY, "Lim Mei Ling", "CLI-1", "Hours?",
            UUID.randomUUID(), NOW.minus(Duration.ofDays(3))), CaseStatus.COMPLETED, Duration.ofHours(1));

        SimilarCases similar = SimilarCases.of(current, List.of(a, b, c, enquiry), Map.of());

        assertThat(similar.completed()).isEqualTo(2);
        assertThat(similar.rejected()).isEqualTo(1);
        assertThat(similar.typicalTime()).isEqualTo(Duration.ofHours(40));
        assertThat(similar.closest()).extracting(s -> s.requestCase().caseNumber()).containsExactly("CASE-2026-3", "CASE-2026-2", "CASE-2026-1");
    }

    @Test
    void checklistItemsAreCountedOverCompletedCases() {
        RequestCase current = dispute("CASE-2026-9", NOW, "Charged twice");
        var a = closed(dispute("CASE-2026-1", NOW.minus(Duration.ofDays(9)), "x"), CaseStatus.COMPLETED, Duration.ofDays(2));
        var b = closed(dispute("CASE-2026-2", NOW.minus(Duration.ofDays(8)), "x"), CaseStatus.COMPLETED, Duration.ofDays(2));
        var rejected = closed(dispute("CASE-2026-3", NOW.minus(Duration.ofDays(7)), "x"), CaseStatus.REJECTED, Duration.ofDays(1));
        Map<UUID, List<CaseRequirement>> checklists = Map.of(
            a.requestCase().id(), List.of(settled(a, RequirementCode.STATEMENT, RequirementStatus.RECEIVED),
                settled(a, RequirementCode.CARD_STATUS, RequirementStatus.NOT_APPLICABLE)),
            b.requestCase().id(), List.of(settled(b, RequirementCode.STATEMENT, RequirementStatus.RECEIVED),
                settled(b, RequirementCode.CARD_STATUS, RequirementStatus.RECEIVED)),
            rejected.requestCase().id(), List.of(settled(rejected, RequirementCode.CARD_STATUS, RequirementStatus.NOT_APPLICABLE)));

        var counts = SimilarCases.of(current, List.of(a, b, rejected), checklists).checklist();

        assertThat(counts).extracting(SimilarCases.ChecklistCount::code)
            .containsExactly(RequirementCode.TRANSACTION_DETAILS, RequirementCode.STATEMENT, RequirementCode.DISPUTE_REASON,
                RequirementCode.CARD_STATUS);
        assertThat(counts.get(1)).isEqualTo(new SimilarCases.ChecklistCount(RequirementCode.STATEMENT, 2, 0, 2));
        assertThat(counts.get(3)).isEqualTo(new SimilarCases.ChecklistCount(RequirementCode.CARD_STATUS, 1, 1, 2));
    }

    @Test
    void theClosestAreThoseWithMostInCommonThenTheMostRecent() {
        RequestCase current = dispute("CASE-2026-9", NOW, "Lazada charged me twice for order 55102233, please refund");
        var recent = closed(dispute("CASE-2026-1", NOW.minus(Duration.ofDays(2)), "A cafe charged a wrong amount"),
            CaseStatus.COMPLETED, Duration.ofHours(10));
        var sameOrder = closed(dispute("CASE-2026-2", NOW.minus(Duration.ofDays(90)), "Order 55102233 from Lazada"),
            CaseStatus.COMPLETED, Duration.ofDays(3));

        var closest = SimilarCases.of(current, List.of(recent, sameOrder), Map.of()).closest();

        assertThat(closest).extracting(s -> s.requestCase().caseNumber()).containsExactly("CASE-2026-2", "CASE-2026-1");
        assertThat(closest.get(0).inCommon()).containsExactly("Both mention 55102233");
        assertThat(closest.get(0).took()).isEqualTo(Duration.ofDays(3));
        assertThat(closest.get(1).inCommon()).isEmpty();
    }

    @Test
    void nothingClosedMeansNothingToShow() {
        SimilarCases similar = SimilarCases.of(dispute("CASE-2026-9", NOW, "x"), List.of(), Map.of());

        assertThat(similar.completed() + similar.rejected()).isZero();
        assertThat(similar.typicalTime()).isNull();
        assertThat(similar.closest()).isEmpty();
    }

    private static SimilarCases.Closed closed(RequestCase c, CaseStatus outcome, Duration took) {
        if (c.id() == null) {
            ReflectionTestUtils.setField(c, "id", UUID.randomUUID());
        }
        c.moveTo(outcome, c.createdAt().plus(took));
        return new SimilarCases.Closed(c, c.createdAt().plus(took));
    }

    private static CaseRequirement settled(SimilarCases.Closed c, RequirementCode code, RequirementStatus status) {
        CaseRequirement r = new CaseRequirement(c.requestCase().id(), code, code.ordinal());
        r.update(status, null, null, "agent-1", NOW);
        return r;
    }

    private static RequestCase dispute(String number, Instant openedAt, String details) {
        RequestCase c = RequestCase.open(number, RequestCategory.TRANSACTION_DISPUTE, "Lim Mei Ling", "CLI-1", details, UUID.randomUUID(),
            openedAt);
        ReflectionTestUtils.setField(c, "id", UUID.randomUUID());
        return c;
    }
}
