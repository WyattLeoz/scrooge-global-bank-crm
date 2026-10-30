package com.scrooge.crm.clientrequest.domain.meetings;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** The timeline names a meeting by its title and date, never by an id. */
class MeetingNoteStoreTest {

    static final Instant STARTED = Instant.parse("2026-10-30T02:00:00Z");

    @Test
    void aMeetingIsNamedByTitleAndDate() {
        assertThat(MeetingNoteStore.describe("Card charge dispute call (2)", STARTED)).isEqualTo("Meeting 'Card charge dispute call (2)' of 30 Oct 2026");
    }

    @Test
    void theDateIsTheSingaporeDayNotTheUtcDay() {
        assertThat(MeetingNoteStore.describe("Late call", Instant.parse("2026-10-29T17:00:00Z"))).isEqualTo("Meeting 'Late call' of 30 Oct 2026");
    }

    @Test
    void aMeetingWithoutATitleIsNamedByDateOnly() {
        assertThat(MeetingNoteStore.describe(null, STARTED)).isEqualTo("Meeting of 30 Oct 2026");
        assertThat(MeetingNoteStore.describe("   ", STARTED)).isEqualTo("Meeting of 30 Oct 2026");
    }

    @Test
    void aVeryLongTitleIsShortened() {
        String described = MeetingNoteStore.describe("x".repeat(300), STARTED);

        assertThat(described).startsWith("Meeting '" + "x".repeat(119) + "…'").endsWith("of 30 Oct 2026");
    }
}
