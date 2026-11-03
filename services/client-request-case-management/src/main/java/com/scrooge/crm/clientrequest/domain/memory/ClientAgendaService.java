package com.scrooge.crm.clientrequest.domain.memory;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.AgendaEvent;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException;
import com.scrooge.crm.clientrequest.domain.notetaker.MeetingNotetaker;
import com.scrooge.crm.clientrequest.domain.notetaker.MeetingNotetakerRepository;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerView;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The agent's meetings with their own clients, from their own Google Calendar: a brief before each one, and a prompt to
 * debrief each one that just ended. Read each time and stored nowhere. An event counts when one of its attendees has the
 * email Client Management holds for one of the agent's clients; an address two clients share is left out, as in Gmail
 * intake. Nothing about the event but its title, its times and whether it is on Google Meet is passed on; the Meet link
 * goes only to the notetaker, when the agent sends one. Only the agent's answer to a debrief prompt is kept, by the
 * event's id, and the notetaker's own record of each bot.
 */
@Service
public class ClientAgendaService {

    static final Duration AHEAD = Duration.ofDays(7);
    static final Duration BEHIND = Duration.ofHours(48);
    static final int MAX_UPCOMING = 10;
    static final int MAX_TO_DEBRIEF = 5;

    private final ClientDirectoryPort directory;
    private final CalendarAccessPort sources;
    private final CalendarPort calendar;
    private final MeetingDebriefRepository debriefs;
    private final NotetakerPort notetaker;
    private final MeetingNotetakerRepository notetakers;
    private final AuditOutboxRepository audits;
    private final TransactionOperations transactions;
    private final Clock clock;

    public ClientAgendaService(ClientDirectoryPort directory, CalendarAccessPort sources, CalendarPort calendar,
                               MeetingDebriefRepository debriefs, NotetakerPort notetaker, MeetingNotetakerRepository notetakers,
                               AuditOutboxRepository audits, TransactionOperations transactions, Clock clock) {
        this.directory = directory;
        this.sources = sources;
        this.calendar = calendar;
        this.debriefs = debriefs;
        this.notetaker = notetaker;
        this.notetakers = notetakers;
        this.audits = audits;
        this.transactions = transactions;
        this.clock = clock;
    }

    public enum CalendarStatus { OK, NOT_CONNECTED, UNAVAILABLE }

    /**
     * One client at one meeting; an event with two of the agent's clients is two meetings.
     *
     * @param googleMeet the event has a Google Meet link, so the notetaker can join it
     * @param notetaker the notetaker the agent sent to this event for this client, if any
     */
    public record Meeting(String eventId, String title, Instant startsAt, Instant endsAt, String clientId, String clientName,
                          boolean googleMeet, NotetakerView notetaker) {

        Instant ends() {
            return endsAt == null ? startsAt : endsAt;
        }
    }

    /**
     * {@code upcoming} are under way or start in the next 7 days, soonest first. {@code toDebrief} ended in the last 48
     * hours and the agent has not yet debriefed or dismissed them, latest first. {@code message} says why the calendar
     * could not be read, when it could not. {@code notetaker} says whether the notetaker can be sent from here.
     */
    public record Agenda(CalendarStatus calendar, String message, boolean notetaker, List<Meeting> upcoming, List<Meeting> toDebrief) {

        public Agenda {
            upcoming = List.copyOf(upcoming);
            toDebrief = List.copyOf(toDebrief);
        }

        static Agenda failed(CalendarStatus status, String message, boolean notetaker) {
            return new Agenda(status, message, notetaker, List.of(), List.of());
        }
    }

    /**
     * An upcoming meeting as the notetaker needs it: its Google Meet link (null when it has none), never passed to the
     * browser or stored, and how many of the agent's clients are in it.
     */
    public record Joinable(Meeting meeting, String meetUrl, int clients) {
    }

    /** The agent's clients by email and their events in the window, or why they could not be read. */
    private record Read(Map<String, ClientContact> byEmail, List<AgendaEvent> events, Agenda failed) {
    }

    public Agenda agenda(String agentId) {
        Instant now = clock.instant();
        Read read = read(agentId, now);
        if (read.failed() != null) {
            return read.failed();
        }
        Map<String, MeetingNotetaker> sent = notetaker.isEnabled() && !read.events().isEmpty()
            ? notetakers.findByAgentIdAndEventIdIn(agentId, read.events().stream().map(AgendaEvent::id).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(MeetingNotetaker::eventId, Function.identity()))
            : Map.of();
        List<Meeting> upcoming = new ArrayList<>();
        List<Meeting> ended = new ArrayList<>();
        for (AgendaEvent event : read.events()) {
            event.clientEmails().stream().sorted().map(read.byEmail()::get).filter(Objects::nonNull).forEach(client -> {
                MeetingNotetaker bot = sent.get(event.id());
                Meeting meeting = new Meeting(event.id(), event.title(), event.start(), event.end(), client.clientId(), client.name(),
                    event.meetUrl() != null, bot != null && bot.clientId().equals(client.clientId())
                        ? NotetakerView.of(bot, event.end() == null ? event.start() : event.end(), now) : null);
                if (meeting.ends().isAfter(now)) {
                    upcoming.add(meeting);
                } else if (meeting.ends().isAfter(now.minus(BEHIND))) {
                    ended.add(meeting);
                }
            });
        }
        upcoming.sort(Comparator.comparing(Meeting::startsAt).thenComparing(Meeting::clientName));
        return new Agenda(CalendarStatus.OK, null, notetaker.isEnabled(), upcoming.stream().limit(MAX_UPCOMING).toList(),
            toDebrief(agentId, ended));
    }

    /**
     * The agent's meeting with this client that has not ended yet, read afresh from their calendar, for the notetaker.
     *
     * @throws MeetingSourceException when the calendar can't be read
     * @throws MailboxException.DirectoryUnavailable when the agent's clients can't be read
     */
    public Optional<Joinable> joinable(String agentId, String eventId, String clientId) {
        Instant now = clock.instant();
        Map<String, ClientContact> byEmail = ClientContact.byEmail(directory.myClients());
        if (byEmail.isEmpty()) {
            return Optional.empty();
        }
        List<AgendaEvent> events = calendar.agenda(sources.calendarAccessToken(agentId).orElse(null), byEmail.keySet(),
            now.minus(BEHIND), now.plus(AHEAD));
        for (AgendaEvent event : events) {
            if (!event.id().equals(eventId)) {
                continue;
            }
            List<ClientContact> clients = event.clientEmails().stream().map(byEmail::get).filter(Objects::nonNull).toList();
            Optional<ClientContact> client = clients.stream().filter(c -> c.clientId().equals(clientId)).findFirst();
            if (client.isEmpty() || !(event.end() == null ? event.start() : event.end()).isAfter(now)) {
                return Optional.empty();
            }
            Meeting meeting = new Meeting(event.id(), event.title(), event.start(), event.end(), clientId, client.get().name(),
                event.meetUrl() != null, null);
            return Optional.of(new Joinable(meeting, event.meetUrl(), clients.size()));
        }
        return Optional.empty();
    }

    private Read read(String agentId, Instant now) {
        Map<String, ClientContact> byEmail;
        try {
            byEmail = ClientContact.byEmail(directory.myClients());
        } catch (MailboxException.DirectoryUnavailable e) {
            return new Read(Map.of(), List.of(), Agenda.failed(CalendarStatus.UNAVAILABLE,
                "Your clients could not be read from Client Management. Try again shortly.", notetaker.isEnabled()));
        }
        if (byEmail.isEmpty()) {
            return new Read(byEmail, List.of(), null);
        }
        try {
            return new Read(byEmail, calendar.agenda(sources.calendarAccessToken(agentId).orElse(null), byEmail.keySet(),
                now.minus(BEHIND), now.plus(AHEAD)), null);
        } catch (MeetingSourceException.NotConnected e) {
            return new Read(byEmail, List.of(), Agenda.failed(CalendarStatus.NOT_CONNECTED, e.getMessage(), notetaker.isEnabled()));
        } catch (MeetingSourceException e) {
            return new Read(byEmail, List.of(), Agenda.failed(CalendarStatus.UNAVAILABLE, e.getMessage(), notetaker.isEnabled()));
        }
    }

    private List<Meeting> toDebrief(String agentId, List<Meeting> ended) {
        if (ended.isEmpty()) {
            return List.of();
        }
        Set<String> eventIds = ended.stream().map(Meeting::eventId).collect(Collectors.toSet());
        Set<String> answered = debriefs.findByAgentIdAndEventIdIn(agentId, eventIds).stream()
            .map(d -> key(d.eventId(), d.clientId())).collect(Collectors.toSet());
        return ended.stream()
            .filter(m -> !answered.contains(key(m.eventId(), m.clientId())))
            .sorted(Comparator.comparing(Meeting::ends).reversed().thenComparing(Meeting::clientName))
            .limit(MAX_TO_DEBRIEF)
            .toList();
    }

    /**
     * The agent debriefed a meeting with one client or had nothing to add. The first answer stands, and it is audited in the
     * same transaction with the client and the outcome only.
     */
    public void record(String agentId, String eventId, String clientId, MeetingDebrief.Outcome outcome) {
        if (debriefs.existsByAgentIdAndEventIdAndClientId(agentId, eventId, clientId)) {
            return;
        }
        Instant now = clock.instant();
        try {
            transactions.executeWithoutResult(status -> {
                debriefs.saveAndFlush(new MeetingDebrief(agentId, eventId, clientId, outcome, now));
                audits.save(AuditOutbox.clientMemoryDebriefAnswered(clientId, agentId, outcome.name(), now));
            });
        } catch (DataIntegrityViolationException e) {
            // Answered by a request a moment before, as from a double click.
        }
    }

    private static String key(String eventId, String clientId) {
        return eventId + "\n" + clientId;
    }
}
