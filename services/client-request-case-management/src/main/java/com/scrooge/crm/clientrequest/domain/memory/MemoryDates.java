package com.scrooge.crm.clientrequest.domain.memory;

import java.time.DayOfWeek;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Month;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;
import java.util.Optional;

/**
 * Turns the model's reading of "in March", "next Friday" or "in three weeks" into a date, counted from the day of the
 * meeting. The model only says which parts were said; the calendar sums are done here. Pure.
 */
public final class MemoryDates {

    /** A moment known to the day is remembered a week before. */
    static final int DAY_LEAD_DAYS = 7;
    /** A moment known only to the month is remembered two weeks before the month starts. */
    static final int MONTH_LEAD_DAYS = 14;
    static final int MAX_YEARS_AHEAD = 5;

    private MemoryDates() {
    }

    public enum Precision { DAY, MONTH }

    /**
     * What was said about when. Each part is null when it was not said. Only one kind is used, in this order: a calendar
     * date (year, month, day), a weekday, then a count of days, weeks or months from the meeting.
     */
    public record When(Integer year, Integer month, Integer day, String weekday, Integer inDays, Integer inWeeks, Integer inMonths) {
    }

    public record Resolved(LocalDate on, Precision precision) {
    }

    /** Empty when nothing usable was said, or what was said is not a real date or is too far away. */
    public static Optional<Resolved> resolve(When when, LocalDate meeting) {
        if (when == null) {
            return Optional.empty();
        }
        if (when.month() != null) {
            return calendar(when, meeting);
        }
        if (when.weekday() != null) {
            return weekday(when.weekday()).map(day -> new Resolved(meeting.with(TemporalAdjusters.next(day)), Precision.DAY));
        }
        if (when.inDays() != null && between(when.inDays(), 0, 366)) {
            return Optional.of(new Resolved(meeting.plusDays(when.inDays()), Precision.DAY));
        }
        if (when.inWeeks() != null && between(when.inWeeks(), 1, 52)) {
            return Optional.of(new Resolved(meeting.plusWeeks(when.inWeeks()), Precision.DAY));
        }
        if (when.inMonths() != null && between(when.inMonths(), 1, 24)) {
            return Optional.of(new Resolved(meeting.plusMonths(when.inMonths()).withDayOfMonth(1), Precision.MONTH));
        }
        return Optional.empty();
    }

    /** The day to bring a moment up: ahead of it, never before tomorrow-of-the-meeting nor before today, and never after it. */
    public static LocalDate remindOn(Resolved moment, LocalDate meeting, LocalDate today) {
        LocalDate ahead = moment.precision() == Precision.DAY
            ? moment.on().minusDays(DAY_LEAD_DAYS)
            : moment.on().withDayOfMonth(1).minusDays(MONTH_LEAD_DAYS);
        LocalDate earliest = latest(meeting.plusDays(1), today);
        LocalDate day = ahead.isBefore(earliest) ? earliest : ahead;
        return day.isAfter(moment.on()) ? null : day;
    }

    /** A promise is brought up on the day it is due, or today when that has passed. */
    public static LocalDate remindOnDue(LocalDate due, LocalDate today) {
        return due.isBefore(today) ? today : due;
    }

    private static Optional<Resolved> calendar(When when, LocalDate meeting) {
        int month = when.month();
        if (!between(month, 1, 12)) {
            return Optional.empty();
        }
        Integer year = when.year();
        if (year != null && !between(year, meeting.getYear() - 1, meeting.getYear() + MAX_YEARS_AHEAD)) {
            return Optional.empty();
        }
        if (when.day() == null) {
            int y = year != null ? year : month < meeting.getMonthValue() ? meeting.getYear() + 1 : meeting.getYear();
            return Optional.of(new Resolved(LocalDate.of(y, month, 1), Precision.MONTH));
        }
        if (!between(when.day(), 1, Month.of(month).maxLength())) {
            return Optional.empty();
        }
        if (year != null) {
            return valid(year, month, when.day()).map(d -> new Resolved(d, Precision.DAY));
        }
        // No year said: the next time that day comes round, counting the meeting day itself.
        for (int y = meeting.getYear(); y <= meeting.getYear() + 4; y++) {
            Optional<LocalDate> date = valid(y, month, when.day());
            if (date.isPresent() && !date.get().isBefore(meeting)) {
                return Optional.of(new Resolved(date.get(), Precision.DAY));
            }
        }
        return Optional.empty();
    }

    private static Optional<LocalDate> valid(int year, int month, int day) {
        try {
            return Optional.of(LocalDate.of(year, month, day));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static Optional<DayOfWeek> weekday(String name) {
        try {
            return Optional.of(DayOfWeek.valueOf(name.strip().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static boolean between(int value, int min, int max) {
        return value >= min && value <= max;
    }

    private static LocalDate latest(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }
}
