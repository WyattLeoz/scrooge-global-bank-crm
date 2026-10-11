package com.scrooge.crm.meetingcopilot.domain.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Invariant 4's three rules, at exact boundaries: relevance window, duplicate
 * removal, and the size budget cap - the Phase 4 exit criterion.
 */
class ContextSelectionPolicyTest {

    private final ContextSelectionPolicy policy = new ContextSelectionPolicy();
    private final Instant reference = Instant.parse("2026-01-15T10:00:00Z");

    private static ContextCandidate candidate(SourceKind kind, String ref, Instant occurredAt, String content) {
        return new ContextCandidate(kind, ref, occurredAt, content);
    }

    @Test
    void includesAnItemExactlyAtTheLookbackBoundary() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(7), Duration.ofDays(1), 10, 10_000);
        ContextCandidate atBoundary =
                candidate(SourceKind.CRM_NOTE, "note-1", reference.minus(Duration.ofDays(7)), "at boundary");

        List<SelectedContextItem> selected = policy.select(List.of(atBoundary), reference, budget);

        assertThat(selected).extracting(SelectedContextItem::sourceRef).containsExactly("note-1");
    }

    @Test
    void excludesAnItemOneNanosecondBeforeTheLookbackBoundary() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(7), Duration.ofDays(1), 10, 10_000);
        ContextCandidate justOutside =
                candidate(SourceKind.CRM_NOTE, "note-1", reference.minus(Duration.ofDays(7)).minusNanos(1), "just outside");

        List<SelectedContextItem> selected = policy.select(List.of(justOutside), reference, budget);

        assertThat(selected).isEmpty();
    }

    @Test
    void includesAnItemExactlyAtTheLookaheadBoundary() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(7), Duration.ofDays(1), 10, 10_000);
        ContextCandidate atBoundary =
                candidate(SourceKind.CALENDAR_EVENT, "evt-1", reference.plus(Duration.ofDays(1)), "at boundary");

        List<SelectedContextItem> selected = policy.select(List.of(atBoundary), reference, budget);

        assertThat(selected).extracting(SelectedContextItem::sourceRef).containsExactly("evt-1");
    }

    @Test
    void excludesAnItemOneNanosecondAfterTheLookaheadBoundary() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(7), Duration.ofDays(1), 10, 10_000);
        ContextCandidate justOutside =
                candidate(SourceKind.CALENDAR_EVENT, "evt-1", reference.plus(Duration.ofDays(1)).plusNanos(1), "just outside");

        List<SelectedContextItem> selected = policy.select(List.of(justOutside), reference, budget);

        assertThat(selected).isEmpty();
    }

    @Test
    void removesADuplicateByNormalizedContentKeepingTheFirstInRankOrder() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(30), Duration.ZERO, 10, 10_000);
        ContextCandidate newer =
                candidate(SourceKind.CRM_NOTE, "note-2", reference.minus(Duration.ofDays(1)), "Client asked about fees.");
        ContextCandidate olderDuplicate =
                candidate(SourceKind.CRM_NOTE, "note-1", reference.minus(Duration.ofDays(2)), "  client   ASKED about FEES.  ");

        List<SelectedContextItem> selected = policy.select(List.of(olderDuplicate, newer), reference, budget);

        assertThat(selected).extracting(SelectedContextItem::sourceRef).containsExactly("note-2");
    }

    @Test
    void capsSelectionAtMaxItems() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(30), Duration.ZERO, 2, 10_000);
        List<ContextCandidate> candidates = List.of(
                candidate(SourceKind.CRM_NOTE, "note-1", reference.minus(Duration.ofDays(1)), "one"),
                candidate(SourceKind.CRM_NOTE, "note-2", reference.minus(Duration.ofDays(2)), "two"),
                candidate(SourceKind.CRM_NOTE, "note-3", reference.minus(Duration.ofDays(3)), "three"));

        List<SelectedContextItem> selected = policy.select(candidates, reference, budget);

        assertThat(selected).extracting(SelectedContextItem::sourceRef).containsExactly("note-1", "note-2");
    }

    @Test
    void stopsAtTheFirstItemThatWouldExceedTheCharacterBudget() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(30), Duration.ZERO, 10, 12);
        List<ContextCandidate> candidates = List.of(
                candidate(SourceKind.CRM_NOTE, "note-1", reference.minus(Duration.ofDays(1)), "0123456789"),
                candidate(SourceKind.CRM_NOTE, "note-2", reference.minus(Duration.ofDays(2)), "abc"));

        List<SelectedContextItem> selected = policy.select(candidates, reference, budget);

        assertThat(selected).extracting(SelectedContextItem::sourceRef).containsExactly("note-1");
    }

    @Test
    void ranksMostRecentFirstAndAssignsOrdinalsInRankOrder() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(30), Duration.ZERO, 10, 10_000);
        ContextCandidate oldest = candidate(SourceKind.CRM_NOTE, "note-old", reference.minus(Duration.ofDays(10)), "oldest");
        ContextCandidate newest = candidate(SourceKind.CRM_NOTE, "note-new", reference.minus(Duration.ofDays(1)), "newest");

        List<SelectedContextItem> selected = policy.select(List.of(oldest, newest), reference, budget);

        assertThat(selected).extracting(SelectedContextItem::sourceRef).containsExactly("note-new", "note-old");
        assertThat(selected).extracting(SelectedContextItem::ordinal).containsExactly(0, 1);
    }

    @Test
    void breaksATieAtTheSameInstantBySourceKindThenSourceRef() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(30), Duration.ZERO, 10, 10_000);
        Instant sameInstant = reference.minus(Duration.ofDays(1));
        ContextCandidate calendarEvent = candidate(SourceKind.CALENDAR_EVENT, "evt-1", sameInstant, "calendar");
        ContextCandidate crmNote = candidate(SourceKind.CRM_NOTE, "note-1", sameInstant, "note");

        List<SelectedContextItem> selected = policy.select(List.of(calendarEvent, crmNote), reference, budget);

        // SourceKind declares CRM_NOTE before CALENDAR_EVENT, so at equal timestamps CRM_NOTE wins the tiebreak.
        assertThat(selected).extracting(SelectedContextItem::sourceRef).containsExactly("note-1", "evt-1");
    }

    // --- what the budget left out (the caller tells the model, so it never reads "cut" as "nothing there") ---

    @Test
    void reportsWhatTheItemCapLeftOut() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(30), Duration.ZERO, 2, 10_000);
        List<ContextCandidate> candidates = List.of(
                candidate(SourceKind.CRM_NOTE, "note-1", reference.minus(Duration.ofDays(1)), "one"),
                candidate(SourceKind.CRM_NOTE, "note-2", reference.minus(Duration.ofDays(2)), "two"),
                candidate(SourceKind.CRM_NOTE, "note-3", reference.minus(Duration.ofDays(3)), "three"));

        ContextSelectionPolicy.Selection selection = policy.selectWithOmissions(candidates, reference, budget);

        assertThat(selection.selected()).extracting(SelectedContextItem::sourceRef).containsExactly("note-1", "note-2");
        assertThat(selection.omittedForBudget()).containsExactly(ContextSelectionPolicy.contentHash("three"));
    }

    @Test
    void reportsEverythingAfterTheFirstCharacterOverflowAsLeftOutEvenIfALaterOneWouldHaveFitted() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(30), Duration.ZERO, 10, 12);
        List<ContextCandidate> candidates = List.of(
                candidate(SourceKind.CRM_NOTE, "note-1", reference.minus(Duration.ofDays(1)), "0123456789"),
                candidate(SourceKind.CRM_NOTE, "note-2", reference.minus(Duration.ofDays(2)), "abc"),
                candidate(SourceKind.CRM_NOTE, "note-3", reference.minus(Duration.ofDays(3)), "d"));

        ContextSelectionPolicy.Selection selection = policy.selectWithOmissions(candidates, reference, budget);

        // The selection stays a prefix of the ranked list (greedy stop), so the later small item is omitted too.
        assertThat(selection.selected()).extracting(SelectedContextItem::sourceRef).containsExactly("note-1");
        assertThat(selection.omittedForBudget())
                .containsExactlyInAnyOrder(ContextSelectionPolicy.contentHash("abc"), ContextSelectionPolicy.contentHash("d"));
    }

    @Test
    void anItemOutsideTheWindowOrAColdDuplicateIsNotABudgetOmission() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(7), Duration.ZERO, 10, 10_000);
        List<ContextCandidate> candidates = List.of(
                candidate(SourceKind.CRM_NOTE, "kept", reference.minus(Duration.ofDays(1)), "Client asked about fees."),
                candidate(SourceKind.CRM_NOTE, "duplicate", reference.minus(Duration.ofDays(2)), "  client ASKED about fees.  "),
                candidate(SourceKind.CRM_NOTE, "too-old", reference.minus(Duration.ofDays(30)), "Ancient history"));

        ContextSelectionPolicy.Selection selection = policy.selectWithOmissions(candidates, reference, budget);

        assertThat(selection.selected()).extracting(SelectedContextItem::sourceRef).containsExactly("kept");
        assertThat(selection.omittedForBudget()).as("excluded for relevance, not for lack of room").isEmpty();
    }

    @Test
    void selectIsExactlyTheSelectedPartOfSelectWithOmissions() {
        ContextBudget budget = new ContextBudget(Duration.ofDays(30), Duration.ZERO, 1, 10_000);
        List<ContextCandidate> candidates = List.of(
                candidate(SourceKind.CRM_NOTE, "note-1", reference.minus(Duration.ofDays(1)), "one"),
                candidate(SourceKind.CRM_NOTE, "note-2", reference.minus(Duration.ofDays(2)), "two"));

        assertThat(policy.select(candidates, reference, budget))
                .isEqualTo(policy.selectWithOmissions(candidates, reference, budget).selected());
    }
}
