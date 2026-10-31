package com.scrooge.crm.clientrequest.domain.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.memory.MemoryDates.Precision;
import com.scrooge.crm.clientrequest.domain.memory.MemoryDates.Resolved;
import com.scrooge.crm.clientrequest.domain.memory.MemoryDates.When;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class MemoryDatesTest {

    /** A Saturday. */
    private static final LocalDate MEETING = LocalDate.of(2026, 10, 31);

    private static When month(Integer year, int month, Integer day) {
        return new When(year, month, day, null, null, null, null);
    }

    @Test
    void aMonthAlreadyPastThisYearIsNextYears() {
        assertThat(MemoryDates.resolve(month(null, 3, null), MEETING)).contains(new Resolved(LocalDate.of(2027, 3, 1), Precision.MONTH));
        assertThat(MemoryDates.resolve(month(null, 12, null), MEETING)).contains(new Resolved(LocalDate.of(2026, 12, 1), Precision.MONTH));
        assertThat(MemoryDates.resolve(month(null, 10, null), MEETING)).contains(new Resolved(LocalDate.of(2026, 10, 1), Precision.MONTH));
    }

    @Test
    void aDayWithoutAYearIsTheNextTimeItComesRound() {
        assertThat(MemoryDates.resolve(month(null, 12, 12), MEETING)).contains(new Resolved(LocalDate.of(2026, 12, 12), Precision.DAY));
        assertThat(MemoryDates.resolve(month(null, 2, 29), MEETING)).contains(new Resolved(LocalDate.of(2028, 2, 29), Precision.DAY));
        assertThat(MemoryDates.resolve(month(null, 10, 31), MEETING)).contains(new Resolved(MEETING, Precision.DAY));
    }

    @Test
    void weekdaysAndCountsAreFromTheMeeting() {
        assertThat(MemoryDates.resolve(new When(null, null, null, "friday", null, null, null), MEETING))
            .contains(new Resolved(LocalDate.of(2026, 11, 6), Precision.DAY));
        assertThat(MemoryDates.resolve(new When(null, null, null, null, 1, null, null), MEETING))
            .contains(new Resolved(LocalDate.of(2026, 11, 1), Precision.DAY));
        assertThat(MemoryDates.resolve(new When(null, null, null, null, null, 2, null), MEETING))
            .contains(new Resolved(LocalDate.of(2026, 11, 14), Precision.DAY));
        assertThat(MemoryDates.resolve(new When(null, null, null, null, null, null, 6), MEETING))
            .contains(new Resolved(LocalDate.of(2027, 4, 1), Precision.MONTH));
    }

    @Test
    void nothingUsableGivesNoDate() {
        assertThat(MemoryDates.resolve(null, MEETING)).isEmpty();
        assertThat(MemoryDates.resolve(new When(null, null, null, null, null, null, null), MEETING)).isEmpty();
        assertThat(MemoryDates.resolve(month(null, 13, null), MEETING)).isEmpty();
        assertThat(MemoryDates.resolve(month(null, 4, 31), MEETING)).isEmpty();
        assertThat(MemoryDates.resolve(month(2040, 4, 1), MEETING)).isEmpty();
        assertThat(MemoryDates.resolve(new When(null, null, null, "someday", null, null, null), MEETING)).isEmpty();
        assertThat(MemoryDates.resolve(new When(null, null, null, null, null, null, 99), MEETING)).isEmpty();
    }

    @Test
    void momentsAreBroughtUpAheadButNeverInThePastOrAfterTheMoment() {
        LocalDate today = MEETING;
        assertThat(MemoryDates.remindOn(new Resolved(LocalDate.of(2026, 12, 12), Precision.DAY), MEETING, today))
            .isEqualTo(LocalDate.of(2026, 12, 5));
        assertThat(MemoryDates.remindOn(new Resolved(LocalDate.of(2027, 3, 1), Precision.MONTH), MEETING, today))
            .isEqualTo(LocalDate.of(2027, 2, 15));
        assertThat(MemoryDates.remindOn(new Resolved(LocalDate.of(2026, 11, 3), Precision.DAY), MEETING, today))
            .isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(MemoryDates.remindOn(new Resolved(MEETING, Precision.DAY), MEETING, today)).isNull();
        // Read a week after the meeting: never a day that has gone.
        assertThat(MemoryDates.remindOn(new Resolved(LocalDate.of(2026, 11, 20), Precision.DAY), MEETING, LocalDate.of(2026, 11, 16)))
            .isEqualTo(LocalDate.of(2026, 11, 16));
    }

    @Test
    void promisesAreBroughtUpWhenDueOrTodayIfLate() {
        assertThat(MemoryDates.remindOnDue(LocalDate.of(2026, 11, 6), MEETING)).isEqualTo(LocalDate.of(2026, 11, 6));
        assertThat(MemoryDates.remindOnDue(LocalDate.of(2026, 11, 6), LocalDate.of(2026, 11, 9))).isEqualTo(LocalDate.of(2026, 11, 9));
    }
}
