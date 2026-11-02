package com.scrooge.crm.engagementoutreach.domain.rules;

import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.LoggingSettings;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * The contact rules for logging an attempt, as one pure class. Rules restrict OUTBOUND contact
 * only and are judged at {@code now}, never replayed at a past moment.
 */
public final class ContactRules {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);

    private final RuleSettings rules;
    private final LoggingSettings logging;
    private final BusinessCalendar calendar;

    public ContactRules(RuleSettings rules, LoggingSettings logging, BusinessCalendar calendar) {
        this.rules = Objects.requireNonNull(rules, "rules");
        this.logging = Objects.requireNonNull(logging, "logging");
        this.calendar = Objects.requireNonNull(calendar, "calendar");
    }

    /**
     * Rules broken by logging this attempt.
     *
     * <ul>
     *   <li>INBOUND: none, ever. A closed client walking into a branch can still be recorded.</li>
     *   <li>CLOSED is a hard block (422). If it applies, it is the only violation returned.</li>
     *   <li>An attempt dated more than {@code backdatedLimitSkipHours} ago gets hard blocks only:
     *       a call made days ago can be recorded, not prevented.</li>
     *   <li>Otherwise every soft violation is returned, so the agent sees them all at once.</li>
     * </ul>
     */
    public List<RuleViolation> checkLog(ContactContext context, Direction direction, Instant occurredAt,
            Instant now) {
        if (direction == Direction.INBOUND) {
            return List.of();
        }
        Optional<RuleViolation> closed = closedAt(context, occurredAt);
        if (closed.isPresent()) {
            return List.of(closed.get());
        }
        if (occurredAt.isBefore(now.minus(Duration.ofHours(logging.backdatedLimitSkipHours())))) {
            return List.of();
        }
        return Stream.of(callbackPending(context, now), cooldown(context, now), rollingLimit(context, now),
                        dailyLimit(context, now))
                .flatMap(Optional::stream)
                .toList();
    }

    /** When a NOT_INTERESTED cooldown ends; null when the client never said not interested. */
    public Instant cooldownUntil(Instant lastNotInterestedAt) {
        return lastNotInterestedAt == null
                ? null
                : lastNotInterestedAt.plus(Duration.ofDays(rules.notInterestedCooldownDays()));
    }

    /** The closure took effect at or before the contact. A genuine earlier call can still be logged. */
    private Optional<RuleViolation> closedAt(ContactContext context, Instant occurredAt) {
        Instant closedAt = context.openClosureAt();
        return closedAt != null && !closedAt.isAfter(occurredAt)
                ? hard(RuleCode.CLOSED, "Client was closed to outreach on " + day(closedAt))
                : Optional.empty();
    }

    private Optional<RuleViolation> callbackPending(ContactContext context, Instant now) {
        Instant due = context.openCallbackDueAt();
        return due != null && due.isAfter(now)
                ? soft(RuleCode.CALLBACK_PENDING, "Callback scheduled for " + dayTime(due), due)
                : Optional.empty();
    }

    private Optional<RuleViolation> cooldown(ContactContext context, Instant now) {
        Instant until = cooldownUntil(context.lastNotInterestedAt());
        return until != null && now.isBefore(until)
                ? soft(RuleCode.COOLDOWN, "Said not interested recently; wait until " + day(until), until)
                : Optional.empty();
    }

    /**
     * At least {@code rollingLimit} outbound attempts in the last {@code rollingWindowDays}. The
     * client is available again once enough attempts leave the window to drop below the limit:
     * the oldest one when exactly at the limit, a later one if earlier overrides went past it.
     */
    private Optional<RuleViolation> rollingLimit(ContactContext context, Instant now) {
        Duration window = Duration.ofDays(rules.rollingWindowDays());
        Instant windowStart = now.minus(window);
        List<Instant> inWindow = context.recentOutbound().stream()
                .filter(at -> at.isAfter(windowStart))
                .sorted()
                .toList();
        if (inWindow.size() < rules.rollingLimit()) {
            return Optional.empty();
        }
        Instant availableFrom = inWindow.get(inWindow.size() - rules.rollingLimit()).plus(window);
        return soft(RuleCode.ROLLING_LIMIT, "Contacted " + inWindow.size() + " times in the last "
                + rules.rollingWindowDays() + " days; next possible " + day(availableFrom), availableFrom);
    }

    /** At least {@code dailyLimit} outbound attempts today (SGT). Lifts at midnight SGT. */
    private Optional<RuleViolation> dailyLimit(ContactContext context, Instant now) {
        LocalDate today = calendar.dateOf(now);
        List<Instant> countedToday = context.recentOutbound().stream()
                .filter(at -> calendar.dateOf(at).equals(today))
                .sorted()
                .toList();
        if (countedToday.size() < rules.dailyLimit()) {
            return Optional.empty();
        }
        Instant latest = countedToday.getLast();
        return soft(RuleCode.DAILY_LIMIT, "Already contacted today at " + TIME.format(latest.atZone(calendar.zone())),
                calendar.startOf(today.plusDays(1)));
    }

    private String day(Instant instant) {
        return DAY.format(calendar.dateOf(instant));
    }

    private String dayTime(Instant instant) {
        return DAY_TIME.format(instant.atZone(calendar.zone()));
    }

    private static Optional<RuleViolation> hard(RuleCode code, String message) {
        return Optional.of(new RuleViolation(code, message, true, null));
    }

    private static Optional<RuleViolation> soft(RuleCode code, String message, Instant availableFrom) {
        return Optional.of(new RuleViolation(code, message, false, availableFrom));
    }
}
