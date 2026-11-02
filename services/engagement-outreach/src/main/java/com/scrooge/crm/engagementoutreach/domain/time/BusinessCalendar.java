package com.scrooge.crm.engagementoutreach.domain.time;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/**
 * "Now" and "today" in the bank's business zone (Asia/Singapore). Instants are stored in UTC;
 * anything a person would call a day is judged here, so the daily limit resets at midnight SGT,
 * not UTC.
 */
public final class BusinessCalendar {

    private final Clock clock;
    private final ZoneId zone;

    public BusinessCalendar(Clock clock, ZoneId zone) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.zone = Objects.requireNonNull(zone, "zone");
    }

    public Instant now() {
        return clock.instant();
    }

    public ZoneId zone() {
        return zone;
    }

    public LocalDate today() {
        return LocalDate.ofInstant(now(), zone);
    }

    public LocalDate dateOf(Instant instant) {
        return LocalDate.ofInstant(instant, zone);
    }

    public Instant startOf(LocalDate date) {
        return date.atStartOfDay(zone).toInstant();
    }

    /** Midnight at the start of tomorrow, SGT: the end of today, and when a daily limit lifts. */
    public Instant startOfTomorrow() {
        return startOf(today().plusDays(1));
    }
}
