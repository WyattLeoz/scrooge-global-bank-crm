package com.scrooge.crm.engagementoutreach.domain.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class BusinessCalendarTest {

    private static final ZoneId SGT = ZoneId.of("Asia/Singapore");

    private static BusinessCalendar at(String instant) {
        return new BusinessCalendar(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), SGT);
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
}
