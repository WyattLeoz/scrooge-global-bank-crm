package com.scrooge.crm.engagementoutreach.domain.queue;

import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackStatus;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactAttemptRepository;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallback;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallbackRepository;
import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Agent's own lists, from Outreach's rows only: the callbacks they booked, and the counts on
 * their home page. No call to Client Management; the queue names clients by id only.
 */
@Service
public class QueueService {

    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 200;

    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

    private final ScheduledCallbackRepository callbacks;
    private final ContactAttemptRepository attempts;
    private final BusinessCalendar calendar;
    private final OutreachEntity entity;

    public QueueService(ScheduledCallbackRepository callbacks, ContactAttemptRepository attempts,
            BusinessCalendar calendar, OutreachEntity entity) {
        this.callbacks = callbacks;
        this.attempts = attempts;
        this.calendar = calendar;
        this.entity = entity;
    }

    /**
     * The Agent's OPEN callbacks due before {@code until}, soonest first, overdue ones included.
     *
     * @param until exclusive; null means the end of today (SGT)
     */
    @Transactional(readOnly = true)
    public List<QueueItem> queue(String agentId, Instant until, int limit) {
        Instant now = calendar.now();
        Instant end = until == null ? calendar.startOfTomorrow() : until;
        return callbacks.findDueBefore(agentId, CallbackStatus.OPEN, end, entity.entity(), PageRequest.of(0, limit))
                .stream()
                .map(callback -> item(callback, now))
                .toList();
    }

    /**
     * @param callbacksDueToday the Agent's OPEN callbacks due before the end of today (SGT), overdue included
     * @param contactedThisWeek distinct clients the Agent contacted outbound since Monday 00:00 (SGT)
     */
    public record Totals(int callbacksDueToday, int contactedThisWeek) {
    }

    @Transactional(readOnly = true)
    public Totals totals(String agentId) {
        Instant weekStart = calendar.startOf(calendar.today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
        return new Totals(
                (int) callbacks.countDueBefore(agentId, CallbackStatus.OPEN, calendar.startOfTomorrow(), entity.entity()),
                (int) attempts.countClientsContactedSince(agentId, Direction.OUTBOUND, weekStart, entity.entity()));
    }

    private QueueItem item(ScheduledCallback callback, Instant now) {
        Instant due = callback.getDueAt();
        boolean overdue = due.isBefore(now);
        String why;
        if (overdue) {
            why = "Callback overdue since " + DAY_TIME.format(due.atZone(calendar.zone()));
        } else if (calendar.dateOf(due).equals(calendar.dateOf(now))) {
            why = "Callback due today at " + TIME.format(due.atZone(calendar.zone()));
        } else {
            why = "Callback due " + DAY_TIME.format(due.atZone(calendar.zone()));
        }
        return new QueueItem(callback.getCallbackId(), QueueItem.Kind.CALLBACK,
                new QueueItem.ClientRef(callback.getClientId()), why, due, overdue);
    }
}
