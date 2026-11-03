package com.scrooge.crm.engagementoutreach.domain.followup;

import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.ClientSummary;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.CompletedCase;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.NoteReminder;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.OpenCase;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.ReminderState;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.Source;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.Sources;
import com.scrooge.crm.engagementoutreach.domain.queue.QueueItem;
import java.text.Collator;
import java.time.Instant;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The Follow-ups board: the clients the Agent should get back to this week, and why. Reasons come from client memory
 * (birthdays, ages 55 and 65, years with the bank, and notes or promises with a remind-me day), from Smart Case Desk (a
 * check-in three days after a case is completed) and from this service (callbacks the client asked for). Each client
 * shows once, in the column of their most pressing reason, with any case still open for them. The same rules the browser
 * used before this endpoint, so both give the same board. Pure.
 */
public final class FollowUpBoard {

    /** "This week" is the next seven days after today. */
    public static final int WEEK_DAYS = 7;
    /** Note reminders are read from this far back, for overdue ones. */
    public static final int LOOKBACK_DAYS = 30;
    /** And this far ahead: the longest lead time, a milestone's two weeks. */
    public static final int LOOKAHEAD_DAYS = 14;
    /** Birthdays, milestones and anniversaries stay overdue this long; a note stays until it is done. */
    public static final int OVERDUE_DAYS = 14;
    /** A completed case brings a check-in this many days later. */
    public static final int CHECK_IN_AFTER_FIX_DAYS = 3;
    public static final Set<Integer> MILESTONE_AGES = Set.of(55, 65);

    private static final ZoneId SINGAPORE = ZoneId.of("Asia/Singapore");
    private static final int TITLE_CHARS = 90;
    private static final Pattern PROMISE = Pattern.compile("^I promised:");
    private static final Pattern KEY_UNSAFE = Pattern.compile("[^A-Za-z0-9-]");

    public enum Kind { BIRTHDAY, MILESTONE, ANNIVERSARY, NOTE, PROMISE, CASE_FIXED, CALLBACK }

    /** In this order of urgency. */
    public enum Column { OVERDUE, TODAY, WEEK }

    /**
     * One reason to follow up. Only the fields for its kind are set.
     *
     * @param reminderKey for client memory reasons: the key Client Management keeps done and snoozed under
     * @param age for a birthday or milestone: the age the client turns
     * @param years for an anniversary: years with the bank
     */
    public record Reason(String id, Kind kind, Column column, LocalDate date, String clientId, String clientName,
            String reminderKey, Integer age, Integer years, NoteReminder note, CompletedCase completedCase,
            QueueItem callback) {
    }

    /**
     * @param reasons most pressing first
     * @param openCases the client's cases still open with this Agent, as Smart Case Desk ordered them
     */
    public record ClientFollowUp(String clientId, String clientName, Column column, LocalDate date, List<Reason> reasons,
            List<OpenCase> openCases) {
    }

    /**
     * @param items most pressing first
     * @param openCases every open case, so a client with no reason due still shows theirs
     * @param unavailable the sources that could not be read; what they would have added is left out
     */
    public record Board(LocalDate today, List<ClientFollowUp> items, List<OpenCase> openCases, Set<Source> unavailable) {
    }

    private FollowUpBoard() {
    }

    public static LocalDate from(LocalDate today) {
        return today.minusDays(LOOKBACK_DAYS);
    }

    public static LocalDate to(LocalDate today) {
        return today.plusDays(LOOKAHEAD_DAYS);
    }

    /** Callbacks are read up to the end of the last day of the week, in Singapore. */
    public static Instant callbacksUntil(LocalDate today) {
        return today.plusDays(WEEK_DAYS + 1L).atStartOfDay(SINGAPORE).toInstant();
    }

    /**
     * The board. Without reminders no client memory reason is shown, since which are done or snoozed is unknown. Without
     * clients there are no birthdays, milestones or anniversaries, and callbacks and check-ins, which need the client to be
     * the Agent's own, are left out. Without cases there are no check-ins and no open cases.
     *
     * @param closed whether a client asked not to be contacted; asked only for clients with a check-in, who then get none
     */
    public static Board build(LocalDate today, Sources sources, List<QueueItem> callbacks, Predicate<String> closed) {
        Set<Source> unavailable = EnumSet.noneOf(Source.class);
        if (sources.clients() == null) {
            unavailable.add(Source.CLIENTS);
        }
        if (sources.reminders() == null) {
            unavailable.add(Source.REMINDERS);
        }
        if (sources.cases() == null) {
            unavailable.add(Source.CASES);
        }
        List<ClientSummary> clients = sources.clients() == null ? List.of() : sources.clients();
        Map<String, String> mine = new HashMap<>();
        clients.stream().filter(c -> !c.deleted()).forEach(c -> mine.putIfAbsent(c.clientId(), c.name()));

        Comparator<String> byName = names();
        List<Reason> reasons = new ArrayList<>();
        if (sources.reminders() != null) {
            List<CompletedCase> completed = sources.cases() == null ? List.of() : sources.cases().completed();
            for (Reason r : memory(today, clients, sources.reminders().notes(), sources.reminders().states(), completed, byName)) {
                // A check-in is for the client's own Agent, and is refused for a client who asked not to be contacted.
                if (r.kind() == Kind.CASE_FIXED && (!mine.containsKey(r.clientId()) || closed.test(r.clientId()))) {
                    continue;
                }
                reasons.add(r);
            }
        }
        for (QueueItem item : callbacks) {
            String clientId = item.client().clientId().toString();
            String name = mine.get(clientId);
            LocalDate date = LocalDate.ofInstant(item.dueAt(), SINGAPORE);
            if (name == null || date.isAfter(today.plusDays(WEEK_DAYS))) {
                continue;
            }
            Column column = item.overdue() || date.isBefore(today) ? Column.OVERDUE : date.equals(today) ? Column.TODAY : Column.WEEK;
            reasons.add(new Reason("callback:" + item.itemId(), Kind.CALLBACK, column, date, clientId, name, null, null, null,
                    null, null, item));
        }

        List<OpenCase> open = sources.cases() == null ? List.of() : sources.cases().open();
        Map<String, List<Reason>> byClient = new LinkedHashMap<>();
        Map<String, String> names = new HashMap<>();
        for (Reason r : reasons) {
            names.putIfAbsent(r.clientId(), r.clientName());
            byClient.computeIfAbsent(r.clientId(), id -> new ArrayList<>()).add(r);
        }
        Comparator<Reason> pressing = Comparator.comparing(Reason::column).thenComparing(Reason::date);
        List<ClientFollowUp> items = new ArrayList<>();
        byClient.forEach((clientId, list) -> {
            List<Reason> sorted = list.stream().sorted(pressing).toList();
            items.add(new ClientFollowUp(clientId, names.get(clientId), sorted.getFirst().column(), sorted.getFirst().date(),
                    sorted, open.stream().filter(c -> clientId.equals(c.clientRef())).toList()));
        });
        items.sort(Comparator.comparing(ClientFollowUp::column).thenComparing(ClientFollowUp::date)
                .thenComparing(ClientFollowUp::clientName, byName));
        return new Board(today, List.copyOf(items), List.copyOf(open), Set.copyOf(unavailable));
    }

    /** Client memory reasons due this week: done ones left out, and snoozed ones until their day. By day, then name. */
    private static List<Reason> memory(LocalDate today, List<ClientSummary> clients, List<NoteReminder> notes,
            List<ReminderState> states, List<CompletedCase> completed, Comparator<String> byName) {
        LocalDate from = from(today);
        LocalDate to = to(today);
        Map<String, ReminderState> state = new HashMap<>();
        states.forEach(s -> state.put(s.clientId() + "|" + s.key(), s));
        List<Reason> candidates = new ArrayList<>(moments(clients, from, to, byName));
        for (NoteReminder n : notes) {
            String title = n.body().length() > TITLE_CHARS ? n.body().substring(0, TITLE_CHARS - 1) + "…" : n.body();
            Kind kind = PROMISE.matcher(title).find() ? Kind.PROMISE : Kind.NOTE;
            candidates.add(reason(kind, "NOTE:" + n.noteId(), n.remindOn(), n.clientId(), n.clientName(), null, null, n, null));
        }
        for (CompletedCase c : completed) {
            LocalDate fixedOn = LocalDate.ofInstant(c.completedAt(), SINGAPORE);
            candidates.add(reason(Kind.CASE_FIXED, "CASE_FIXED:" + keyPart(c.caseNumber()), fixedOn.plusDays(CHECK_IN_AFTER_FIX_DAYS),
                    c.clientRef(), c.clientName(), null, null, null, c));
        }
        List<Reason> kept = new ArrayList<>();
        for (Reason r : candidates) {
            ReminderState s = state.get(r.clientId() + "|" + r.reminderKey());
            if (s != null && "DONE".equals(s.status())) {
                continue;
            }
            if (s != null && "SNOOZED".equals(s.status()) && s.snoozedUntil() != null && s.snoozedUntil().isAfter(today)) {
                continue;
            }
            if (r.date().isAfter(today.plusDays(WEEK_DAYS))) {
                continue;
            }
            boolean event = r.kind() == Kind.BIRTHDAY || r.kind() == Kind.MILESTONE || r.kind() == Kind.ANNIVERSARY;
            if (event && r.date().isBefore(today.minusDays(OVERDUE_DAYS))) {
                continue;
            }
            Column column = r.date().isBefore(today) ? Column.OVERDUE : r.date().equals(today) ? Column.TODAY : Column.WEEK;
            kept.add(new Reason(r.id(), r.kind(), column, r.date(), r.clientId(), r.clientName(), r.reminderKey(), r.age(),
                    r.years(), r.note(), r.completedCase(), null));
        }
        kept.sort(Comparator.comparing(Reason::date).thenComparing(Reason::clientName, byName));
        return kept;
    }

    /** Birthdays, milestone ages and the first and every fifth year with the bank between from and to, inclusive. */
    private static List<Reason> moments(List<ClientSummary> clients, LocalDate from, LocalDate to, Comparator<String> byName) {
        List<Reason> moments = new ArrayList<>();
        for (ClientSummary c : clients) {
            if (c.deleted()) {
                continue;
            }
            for (int year = from.getYear(); year <= to.getYear(); year++) {
                if (c.dateOfBirth() != null) {
                    LocalDate birthday = yearly(year, c.dateOfBirth());
                    int age = year - c.dateOfBirth().getYear();
                    if (age > 0 && within(birthday, from, to)) {
                        Kind kind = MILESTONE_AGES.contains(age) ? Kind.MILESTONE : Kind.BIRTHDAY;
                        moments.add(reason(kind, kind + ":" + birthday, birthday, c.clientId(), c.name(), age, null, null, null));
                    }
                }
                if (c.joinedOn() != null) {
                    int years = year - c.joinedOn().getYear();
                    LocalDate anniversary = yearly(year, c.joinedOn());
                    if ((years == 1 || (years > 0 && years % 5 == 0)) && within(anniversary, from, to)) {
                        moments.add(reason(Kind.ANNIVERSARY, Kind.ANNIVERSARY + ":" + anniversary, anniversary, c.clientId(), c.name(),
                                null, years, null, null));
                    }
                }
            }
        }
        moments.sort(Comparator.comparing(Reason::date).thenComparing(Reason::clientName, byName));
        return moments;
    }

    private static Reason reason(Kind kind, String key, LocalDate date, String clientId, String clientName, Integer age,
            Integer years, NoteReminder note, CompletedCase completedCase) {
        return new Reason("memory:" + key, kind, null, date, clientId, clientName, key, age, years, note, completedCase, null);
    }

    /** The day in a given year; 29 February falls on 28 February in other years. */
    private static LocalDate yearly(int year, LocalDate day) {
        return MonthDay.from(day).atYear(year);
    }

    private static boolean within(LocalDate day, LocalDate from, LocalDate to) {
        return !day.isBefore(from) && !day.isAfter(to);
    }

    private static String keyPart(String value) {
        String safe = KEY_UNSAFE.matcher(value).replaceAll("-");
        return safe.length() > 60 ? safe.substring(0, 60) : safe;
    }

    private static Comparator<String> names() {
        Collator collator = Collator.getInstance(Locale.ENGLISH);
        return Comparator.nullsFirst(collator::compare);
    }
}
