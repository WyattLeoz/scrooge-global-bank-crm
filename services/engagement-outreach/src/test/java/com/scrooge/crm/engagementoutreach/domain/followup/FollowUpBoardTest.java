package com.scrooge.crm.engagementoutreach.domain.followup;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpBoard.Board;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpBoard.ClientFollowUp;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpBoard.Column;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpBoard.Kind;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpBoard.Reason;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.Cases;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.ClientSummary;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.CompletedCase;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.NoteReminder;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.OpenCase;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.ReminderState;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.Reminders;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.Source;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.Sources;
import com.scrooge.crm.engagementoutreach.domain.queue.QueueItem;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FollowUpBoardTest {

    /** Thursday 5 November 2026 in Singapore. */
    static final LocalDate TODAY = LocalDate.of(2026, 11, 5);

    static final String AMELIA = "6be302d5-0a47-4b51-afa9-2a2f20c92d7c";
    static final String KENJI = "0e9cbb57-3c61-4c39-8a5e-0d2f3f2b9d11";
    static final String ROSE = "5d4b7d8e-8c3e-4a3e-9f6a-1b2c3d4e5f60";

    /** Turns 55 today, so a milestone, and joined the bank five years ago on 12 November. */
    static final ClientSummary AMELIA_TAN = new ClientSummary(AMELIA, "Amelia Tan", LocalDate.of(1971, 11, 5),
            LocalDate.of(2021, 11, 12), false);
    /** A birthday on Monday 9 November. */
    static final ClientSummary KENJI_WATANABE = new ClientSummary(KENJI, "Kenji Watanabe", LocalDate.of(1990, 11, 9),
            LocalDate.of(2024, 3, 1), false);
    static final ClientSummary ROSE_DELETED = new ClientSummary(ROSE, "Rose Lim", LocalDate.of(1980, 11, 6),
            LocalDate.of(2020, 1, 1), true);

    static final NoteReminder PROMISE = new NoteReminder("2f1d0c3a-1111-4a1a-9a1a-000000000001", KENJI, "Kenji Watanabe",
            "I promised: send the new fixed deposit rates", LocalDate.of(2026, 11, 3));
    static final NoteReminder NOTE = new NoteReminder("2f1d0c3a-1111-4a1a-9a1a-000000000002", AMELIA, "Amelia Tan",
            "Rachel's wedding is in March", LocalDate.of(2026, 11, 20));
    static final CompletedCase FIXED = new CompletedCase("CASE-2026-0042", KENJI, "Kenji Watanabe", "TRANSACTION_DISPUTE",
            Instant.parse("2026-11-02T02:00:00Z"), false);
    static final OpenCase OPEN = new OpenCase("CASE-2026-0050", AMELIA, "Amelia Tan", "CHANGE_OF_DETAILS", "IN_REVIEW",
            Instant.parse("2026-11-10T10:00:00Z"), "ON_TRACK");

    static Sources everything(List<ReminderState> states) {
        return new Sources(List.of(AMELIA_TAN, KENJI_WATANABE, ROSE_DELETED), new Reminders(List.of(PROMISE, NOTE), states),
                new Cases(List.of(OPEN), List.of(FIXED)));
    }

    static QueueItem callback(String clientId, Instant dueAt, boolean overdue) {
        return new QueueItem(UUID.randomUUID(), QueueItem.Kind.CALLBACK, new QueueItem.ClientRef(UUID.fromString(clientId)),
                "Callback due", dueAt, overdue);
    }

    static Board build(Sources sources, List<QueueItem> callbacks, Set<String> closed) {
        return FollowUpBoard.build(TODAY, sources, callbacks, closed::contains);
    }

    @Test
    void eachClientShowsOnceInTheColumnOfTheirMostPressingReasonWithTheirOpenCases() {
        QueueItem amelia = callback(AMELIA, Instant.parse("2026-11-07T08:00:00Z"), false);

        Board board = build(everything(List.of()), List.of(amelia), Set.of());

        assertThat(board.unavailable()).isEmpty();
        assertThat(board.items()).extracting(ClientFollowUp::clientName, ClientFollowUp::column, ClientFollowUp::date)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Kenji Watanabe", Column.OVERDUE, LocalDate.of(2026, 11, 3)),
                        org.assertj.core.groups.Tuple.tuple("Amelia Tan", Column.TODAY, TODAY));
        ClientFollowUp kenji = board.items().getFirst();
        assertThat(kenji.reasons()).extracting(Reason::kind, Reason::reminderKey).containsExactly(
                org.assertj.core.groups.Tuple.tuple(Kind.PROMISE, "NOTE:" + PROMISE.noteId()),
                org.assertj.core.groups.Tuple.tuple(Kind.CASE_FIXED, "CASE_FIXED:CASE-2026-0042"),
                org.assertj.core.groups.Tuple.tuple(Kind.BIRTHDAY, "BIRTHDAY:2026-11-09"));
        assertThat(kenji.reasons().get(1).date()).isEqualTo(LocalDate.of(2026, 11, 5));
        assertThat(kenji.reasons().get(1).column()).isEqualTo(Column.TODAY);
        assertThat(kenji.reasons().get(2).age()).isEqualTo(36);
        assertThat(kenji.openCases()).isEmpty();

        ClientFollowUp ameliaRow = board.items().get(1);
        assertThat(ameliaRow.reasons()).extracting(Reason::kind)
                .containsExactly(Kind.MILESTONE, Kind.CALLBACK, Kind.ANNIVERSARY);
        assertThat(ameliaRow.reasons().getFirst().age()).isEqualTo(55);
        assertThat(ameliaRow.reasons().get(1).id()).isEqualTo("callback:" + amelia.itemId());
        assertThat(ameliaRow.reasons().get(1).callback()).isEqualTo(amelia);
        assertThat(ameliaRow.reasons().get(2).years()).isEqualTo(5);
        assertThat(ameliaRow.openCases()).containsExactly(OPEN);
        assertThat(board.openCases()).containsExactly(OPEN);
    }

    @Test
    void onlyThisWeekIsShownAndADeletedClientIsLeftOut() {
        Board board = build(everything(List.of()), List.of(callback(KENJI, Instant.parse("2026-11-13T02:00:00Z"), false)), Set.of());

        assertThat(board.items()).flatExtracting(ClientFollowUp::reasons).extracting(Reason::id)
                .doesNotContain("memory:NOTE:" + NOTE.noteId())
                .noneMatch(id -> id.startsWith("callback:"));
        assertThat(board.items()).extracting(ClientFollowUp::clientId).doesNotContain(ROSE);
    }

    @Test
    void doneReasonsAreLeftOutAndSnoozedOnesUntilTheirDay() {
        List<ReminderState> states = List.of(
                new ReminderState(KENJI, "NOTE:" + PROMISE.noteId(), "DONE", null),
                new ReminderState(KENJI, "BIRTHDAY:2026-11-09", "SNOOZED", LocalDate.of(2026, 11, 6)),
                new ReminderState(AMELIA, "MILESTONE:2026-11-05", "SNOOZED", TODAY));

        Board board = build(everything(states), List.of(), Set.of());

        assertThat(board.items()).flatExtracting(ClientFollowUp::reasons).extracting(Reason::reminderKey)
                .containsExactlyInAnyOrder("CASE_FIXED:CASE-2026-0042", "MILESTONE:2026-11-05", "ANNIVERSARY:2026-11-12");
    }

    @Test
    void aClientClosedToOutreachGetsNoCheckIn() {
        Board board = build(everything(List.of()), List.of(), Set.of(KENJI));

        assertThat(board.items()).flatExtracting(ClientFollowUp::reasons).extracting(Reason::kind).doesNotContain(Kind.CASE_FIXED);
    }

    @Test
    void anOldBirthdayDropsOffAfterTwoWeeksButANoteStaysUntilDone() {
        LocalDate later = LocalDate.of(2026, 11, 25);
        NoteReminder old = new NoteReminder("2f1d0c3a-1111-4a1a-9a1a-000000000003", KENJI, "Kenji Watanabe", "Ask about NS",
                LocalDate.of(2026, 10, 27));

        Board board = FollowUpBoard.build(later, new Sources(List.of(KENJI_WATANABE), new Reminders(List.of(old), List.of()),
                new Cases(List.of(), List.of())), List.of(), id -> false);

        assertThat(board.items()).flatExtracting(ClientFollowUp::reasons).extracting(Reason::kind, Reason::column)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(Kind.NOTE, Column.OVERDUE));
    }

    @Test
    void withTheCaseServiceDownThereAreNoCheckInsOrOpenCasesAndItIsNamed() {
        Sources sources = new Sources(List.of(AMELIA_TAN, KENJI_WATANABE), new Reminders(List.of(PROMISE), List.of()), null);

        Board board = build(sources, List.of(), Set.of());

        assertThat(board.unavailable()).containsExactly(Source.CASES);
        assertThat(board.openCases()).isEmpty();
        assertThat(board.items()).flatExtracting(ClientFollowUp::reasons).extracting(Reason::kind)
                .contains(Kind.PROMISE, Kind.MILESTONE).doesNotContain(Kind.CASE_FIXED);
    }

    @Test
    void withRemindersDownNoClientMemoryReasonShowsSinceWhatIsDoneIsUnknown() {
        Sources sources = new Sources(List.of(AMELIA_TAN), null, new Cases(List.of(OPEN), List.of(FIXED)));

        Board board = build(sources, List.of(callback(AMELIA, Instant.parse("2026-11-04T02:00:00Z"), true)), Set.of());

        assertThat(board.unavailable()).containsExactly(Source.REMINDERS);
        assertThat(board.items()).singleElement().satisfies(row -> {
            assertThat(row.reasons()).extracting(Reason::kind).containsExactly(Kind.CALLBACK);
            assertThat(row.column()).isEqualTo(Column.OVERDUE);
            assertThat(row.openCases()).containsExactly(OPEN);
        });
    }

    @Test
    void withClientsDownOnlyNotesShowSinceCallbacksAndCheckInsNeedTheClientToBeTheAgents() {
        Sources sources = new Sources(null, new Reminders(List.of(PROMISE), List.of()), new Cases(List.of(), List.of(FIXED)));

        Board board = build(sources, List.of(callback(KENJI, Instant.parse("2026-11-05T08:00:00Z"), false)), Set.of());

        assertThat(board.unavailable()).containsExactly(Source.CLIENTS);
        assertThat(board.items()).flatExtracting(ClientFollowUp::reasons).extracting(Reason::kind).containsExactly(Kind.PROMISE);
    }

    @Test
    void aLongNoteIsAPromiseOnlyWhenItStartsSoAndKeysAreSafe() {
        NoteReminder note = new NoteReminder("n-1", KENJI, "Kenji Watanabe", "Remember: I promised: nothing", TODAY);
        CompletedCase odd = new CompletedCase("CASE/2026 #7", KENJI, "Kenji Watanabe", "GENERAL_ENQUIRY",
                Instant.parse("2026-11-02T00:00:00Z"), true);

        Board board = build(new Sources(List.of(KENJI_WATANABE), new Reminders(List.of(note), List.of()),
                new Cases(List.of(), List.of(odd))), List.of(), Set.of());

        assertThat(board.items()).flatExtracting(ClientFollowUp::reasons).extracting(Reason::reminderKey)
                .contains("NOTE:n-1", "CASE_FIXED:CASE-2026--7");
        assertThat(board.items()).flatExtracting(ClientFollowUp::reasons).filteredOn(r -> r.note() != null)
                .extracting(Reason::kind).containsExactly(Kind.NOTE);
    }

    @Test
    void callbacksAreReadToTheEndOfTheWeeksLastDayInSingapore() {
        assertThat(FollowUpBoard.callbacksUntil(TODAY)).isEqualTo(Instant.parse("2026-11-12T16:00:00Z"));
        assertThat(FollowUpBoard.from(TODAY)).isEqualTo(LocalDate.of(2026, 10, 6));
        assertThat(FollowUpBoard.to(TODAY)).isEqualTo(LocalDate.of(2026, 11, 19));
    }
}
