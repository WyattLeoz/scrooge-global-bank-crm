package com.scrooge.crm.engagementoutreach.domain.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BusinessCalendarTest {

    private static final ZoneId SGT = ZoneId.of("Asia/Singapore");

    private static BusinessCalendar at(String instant) {
        return new BusinessCalendar(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), SGT);
    }

    /** Midnight SGT on {@code date}, as an instant. */
    private static Instant sgtMidnight(String date) {
        return LocalDate.parse(date).atStartOfDay(SGT).toInstant();
    }

    @Test
    void oneMinuteBeforeMidnightSgtIsStillToday() {
        BusinessCalendar calendar = at("2026-10-13T15:59:00Z"); // 23:59 SGT

        assertThat(calendar.today()).isEqualTo(LocalDate.of(2026, 10, 13));
        assertThat(calendar.startOfTomorrow()).isEqualTo(Instant.parse("2026-10-13T16:00:00Z"));
    }

    @Test
    void oneMinuteAfterMidnightSgtIsTomorrowEvenThoughUtcIsNot() {
        BusinessCalendar calendar = at("2026-10-13T16:01:00Z"); // 00:01 SGT on the 14th, still the 13th in UTC

        assertThat(calendar.today()).isEqualTo(LocalDate.of(2026, 10, 14));
        assertThat(calendar.startOfTomorrow()).isEqualTo(Instant.parse("2026-10-14T16:00:00Z"));
    }

    @ParameterizedTest(name = "{0} -> {1}: {2} months")
    @CsvSource({
            "2026-01-31, 2026-02-27, 0",
            "2026-01-31, 2026-02-28, 1",   // 31 Jan + 1 month clamps to 28 Feb
            "2027-01-31, 2028-02-29, 13",  // leap year
            "2026-04-13, 2026-10-12, 5",   // the day before six months
            "2026-04-13, 2026-10-13, 6",   // exactly six months
            "2025-10-13, 2026-10-13, 12",
            "2026-08-31, 2027-02-28, 6",
            "2026-10-13, 2026-10-13, 0",
            "2026-10-14, 2026-10-13, 0",   // 'to' before 'from' clamps to 0
    })
    void wholeMonthsBetweenCountsCalendarMonthsInSgt(String from, String to, long expected) {
        BusinessCalendar calendar = at("2026-10-13T00:00:00Z");

        assertThat(calendar.wholeMonthsBetween(sgtMidnight(from), sgtMidnight(to))).isEqualTo(expected);
    }

    @Test
    void monthsAreJudgedOnSgtDatesNotUtcDates() {
        BusinessCalendar calendar = at("2026-10-13T00:00:00Z");
        // 13 Apr 20:00 UTC is already 14 Apr in SGT, so six months are not up until 14 Oct SGT.
        Instant lastActivity = Instant.parse("2026-04-13T20:00:00Z");

        assertThat(calendar.wholeMonthsBetween(lastActivity, Instant.parse("2026-10-13T12:00:00Z"))).isEqualTo(5);
        assertThat(calendar.wholeMonthsBetween(lastActivity, Instant.parse("2026-10-13T16:00:00Z"))).isEqualTo(6);
    }
}
