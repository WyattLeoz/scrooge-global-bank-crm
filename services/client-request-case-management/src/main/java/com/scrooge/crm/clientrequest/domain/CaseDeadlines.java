package com.scrooge.crm.clientrequest.domain;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * When a case is due: a number of working days after it opened, by category, keeping the time of day. Working days are
 * Monday to Friday in Singapore; public holidays are not counted out. The V16 migration gave existing cases the same
 * deadline in SQL. Pure.
 */
public final class CaseDeadlines {

    /** A case due within this long, or already past it, is shown as due soon. */
    public static final Duration DUE_SOON = Duration.ofHours(24);
    private static final ZoneId SINGAPORE = ZoneId.of("Asia/Singapore");

    private CaseDeadlines() {
    }

    /** How an open case stands against its deadline. */
    public enum State { ON_TRACK, DUE_SOON, OVERDUE }

    public static int workingDays(RequestCategory category) {
        return switch (category) {
            case TRANSACTION_DISPUTE -> 3;
            case PERSONAL_DETAILS_CHANGE -> 5;
            case GENERAL_ENQUIRY -> 2;
        };
    }

    public static Instant dueAt(RequestCategory category, Instant openedAt) {
        ZonedDateTime day = openedAt.atZone(SINGAPORE);
        int left = workingDays(category);
        while (left > 0) {
            day = day.plusDays(1);
            if (day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY) {
                left--;
            }
        }
        return day.toInstant();
    }

    /** Null for a closed case or one with no deadline. */
    public static State state(CaseStatus status, Instant dueAt, Instant now) {
        if (status.isTerminal() || dueAt == null) {
            return null;
        }
        if (!now.isBefore(dueAt)) {
            return State.OVERDUE;
        }
        return Duration.between(now, dueAt).compareTo(DUE_SOON) <= 0 ? State.DUE_SOON : State.ON_TRACK;
    }
}
