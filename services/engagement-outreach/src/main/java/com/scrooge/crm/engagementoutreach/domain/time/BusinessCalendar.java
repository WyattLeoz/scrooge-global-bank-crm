package com.scrooge.crm.engagementoutreach.domain.time;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * "Now", "today" and month arithmetic in the bank's business zone (Asia/Singapore). Instants are
 * stored in UTC; anything a person would call a day or a month is judged here, so the daily
 * limit resets at midnight SGT, not UTC.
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

    /** Midnight at the start of tomorrow, SGT: when a daily limit lifts. */
    public Instant startOfTomorrow() {
        return startOf(today().plusDays(1));
    }

    /**
     * Whole calendar months from {@code from} to {@code to}, compared as SGT dates. See
     * {@link #wholeMonthsBetween(LocalDate, LocalDate)}.
     */
    public long wholeMonthsBetween(Instant from, Instant to) {
        return wholeMonthsBetween(dateOf(from), dateOf(to));
    }

    /**
     * Whole calendar months from {@code start} to {@code end}. A month counts once {@code end}
     * reaches the same day-of-month, or the month's last day when that day doesn't exist: 31 Jan
     * to 28 Feb is one month. Returns 0 when {@code end} is not after {@code start}.
     */
    public long wholeMonthsBetween(LocalDate start, LocalDate end) {
        if (!end.isAfter(start)) {
            return 0;
        }
        long months = ChronoUnit.MONTHS.between(start, end);
        // ChronoUnit counts 31 Jan -> 28 Feb as 0 months; plusMonths clamps to month end, which
        // is how a person reads "one month after 31 January".
        return start.plusMonths(months + 1).isAfter(end) ? months : months + 1;
    }
}
