package com.scrooge.crm.clientrequest.domain.memory;

import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.AgendaEvent;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * The agent's meetings with their own clients, from their own Google Calendar: a brief before each one, and a prompt to
 * debrief each one that just ended. Read each time and stored nowhere. An event counts when one of its attendees has the
 * email Client Management holds for one of the agent's clients; an address two clients share is left out, as in Gmail
 * intake. Nothing about the event but its title and times is passed on. Only the agent's answer to a debrief prompt is
 * kept, by the event's id.
 */
@Service
public class ClientAgendaService {

    static final Duration AHEAD = Duration.ofDays(7);
    static final Duration BEHIND = Duration.ofHours(48);
    static final int MAX_UPCOMING = 10;
    static final int MAX_TO_DEBRIEF = 5;

    private final ClientDirectoryPort directory;
    private final MeetingSourceService sources;
    private final CalendarPort calendar;
    private final MeetingDebriefRepository debriefs;
    private final Clock clock;

    public ClientAgendaService(ClientDirectoryPort directory, MeetingSourceService sources, CalendarPort calendar,
                               MeetingDebriefRepository debriefs, Clock clock) {
        this.directory = directory;
        this.sources = sources;
        this.calendar = calendar;
        this.debriefs = debriefs;
        this.clock = clock;
    }

    public enum CalendarStatus { OK, NOT_CONNECTED, UNAVAILABLE }

    /** One client at one meeting; an event with two of the agent's clients is two meetings. */
    public record Meeting(String eventId, String title, Instant startsAt, Instant endsAt, String clientId, String clientName) {

        Instant ends() {
            return endsAt == null ? startsAt : endsAt;
        }
    }

    /**
     * {@code upcoming} are under way or start in the next 7 days, soonest first. {@code toDebrief} ended in the last 48
     * hours and the agent has not yet debriefed or dismissed them, latest first. {@code message} says why the calendar
     * could not be read, when it could not.
     */
    public record Agenda(CalendarStatus calendar, String message, List<Meeting> upcoming, List<Meeting> toDebrief) {

        public Agenda {
            upcoming = List.copyOf(upcoming);
            toDebrief = List.copyOf(toDebrief);
        }

        static Agenda failed(CalendarStatus status, String message) {
            return new Agenda(status, message, List.of(), List.of());
        }
    }

    public Agenda agenda(String agentId) {
        Instant now = clock.instant();
        Map<String, ClientContact> byEmail;
        try {
            byEmail = MailIntakeService.clientsByEmail(directory.myClients());
        } catch (MailboxException.DirectoryUnavailable e) {
            return Agenda.failed(CalendarStatus.UNAVAILABLE, "Your clients could not be read from Client Management. Try again shortly.");
        }
        if (byEmail.isEmpty()) {
            return new Agenda(CalendarStatus.OK, null, List.of(), List.of());
        }
        List<AgendaEvent> events;
        try {
            events = calendar.agenda(sources.calendarAccessToken(agentId).orElse(null), byEmail.keySet(), now.minus(BEHIND),
                now.plus(AHEAD));
        } catch (MeetingSourceException.NotConnected e) {
            return Agenda.failed(CalendarStatus.NOT_CONNECTED, e.getMessage());
        } catch (MeetingSourceException e) {
            return Agenda.failed(CalendarStatus.UNAVAILABLE, e.getMessage());
        }
        List<Meeting> upcoming = new ArrayList<>();
        List<Meeting> ended = new ArrayList<>();
        for (AgendaEvent event : events) {
            event.clientEmails().stream().sorted().map(byEmail::get).filter(Objects::nonNull).forEach(client -> {
                Meeting meeting = new Meeting(event.id(), event.title(), event.start(), event.end(), client.clientId(), client.name());
                if (meeting.ends().isAfter(now)) {
                    upcoming.add(meeting);
                } else if (meeting.ends().isAfter(now.minus(BEHIND))) {
                    ended.add(meeting);
                }
            });
        }
        upcoming.sort(Comparator.comparing(Meeting::startsAt).thenComparing(Meeting::clientName));
        return new Agenda(CalendarStatus.OK, null, upcoming.stream().limit(MAX_UPCOMING).toList(), toDebrief(agentId, ended));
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

    /** The agent debriefed a meeting with one client or had nothing to add. The first answer stands. */
    public void record(String agentId, String eventId, String clientId, MeetingDebrief.Outcome outcome) {
        if (debriefs.existsByAgentIdAndEventIdAndClientId(agentId, eventId, clientId)) {
            return;
        }
        try {
            debriefs.saveAndFlush(new MeetingDebrief(agentId, eventId, clientId, outcome, clock.instant()));
        } catch (DataIntegrityViolationException e) {
            // Answered by a request a moment before, as from a double click.
        }
    }

    private static String key(String eventId, String clientId) {
        return eventId + "\n" + clientId;
    }
}
