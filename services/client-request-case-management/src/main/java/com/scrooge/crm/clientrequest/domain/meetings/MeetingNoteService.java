package com.scrooge.crm.clientrequest.domain.meetings;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.CaseRequirement;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.RequirementStatus;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.CalendarEvent;
import com.scrooge.crm.clientrequest.domain.notetaker.MeetingNotetaker;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort.Line;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerService;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerTranscripts;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Meetings on a case: finding the client's meetings in the agent's Calendar, and the ones the AI notetaker heard whose
 * transcript it still holds (nothing is stored by looking), and adding one of those. Adding reads that one transcript, has
 * the model pick out case facts, checks them in code and stores only what passed; the transcript is never stored here, and
 * the notetaker deletes it once the agent answers the debrief prompt or 48 hours after the meeting. Not transactional: the
 * notetaker, Calendar and model calls happen without a database connection held, and {@link MeetingNoteStore} writes the
 * note and its timeline entry together.
 */
@Service
public class MeetingNoteService {

    static final Duration LOOK_BACK_BEFORE_CASE = Duration.ofDays(30);
    static final Duration LOOK_AHEAD = Duration.ofDays(14);
    /** A meeting the Calendar no longer shows, such as one deleted since, is still listed under this title. */
    static final String UNTITLED = "Google Meet call";

    private final CaseService cases;
    private final ClientDirectoryPort directory;
    private final MeetingSourceService sources;
    private final CalendarPort calendar;
    private final NotetakerService notetakers;
    private final MeetingFactExtractor extractor;
    private final MeetingNoteStore store;
    private final CaseMeetingNoteRepository notes;
    private final Clock clock;

    public MeetingNoteService(CaseService cases, ClientDirectoryPort directory, MeetingSourceService sources, CalendarPort calendar,
                              NotetakerService notetakers, MeetingFactExtractor extractor, MeetingNoteStore store,
                              CaseMeetingNoteRepository notes, Clock clock) {
        this.cases = cases;
        this.directory = directory;
        this.sources = sources;
        this.calendar = calendar;
        this.notetakers = notetakers;
        this.extractor = extractor;
        this.store = store;
        this.notes = notes;
        this.clock = clock;
    }

    public enum LookupStatus { NOT_RUN, OK, PARTIAL, UNAVAILABLE, NO_CLIENT_EMAIL, CASE_CLOSED, READ_ONLY }

    public record Lookup(LookupStatus status, String message) {
    }

    /** A past meeting with the client. {@code transcriptId}, the notetaker's id, is null when only the Calendar knows of it. */
    public record Candidate(String transcriptId, String title, Instant startedAt, Integer durationSeconds, boolean hasTranscript,
                            boolean alreadyAdded) {
    }

    public record NextMeeting(String title, Instant startsAt) {
    }

    public record Overview(List<CaseMeetingNote> notes, List<Candidate> candidates, NextMeeting nextMeeting, Lookup lookup) {
    }

    public record Added(CaseMeetingNote note, boolean created) {
    }

    /** The case's stored notes, and with {@code find} the client's meetings from the agent's own Calendar and notetaker. */
    public Overview overview(String caseNumber, String agentId, boolean find) {
        CaseDetail detail = cases.get(caseNumber, agentId);
        RequestCase requestCase = detail.view().requestCase();
        List<CaseMeetingNote> stored = notes.findByCaseIdAndRemovedAtIsNullOrderByStartedAtDesc(requestCase.id());
        if (!find) {
            return new Overview(stored, List.of(), null, new Lookup(LookupStatus.NOT_RUN, null));
        }
        if (!cases.isAssignedTo(requestCase, agentId)) {
            return empty(stored, LookupStatus.READ_ONLY, "Only the agent on this case can look for meetings.");
        }
        if (requestCase.status().isTerminal()) {
            return empty(stored, LookupStatus.CASE_CLOSED, "This case is closed, so no meetings can be added.");
        }
        ClientEmail email = clientEmail(requestCase);
        if (email.address() == null) {
            return empty(stored, email.status(), email.message());
        }
        return lookup(requestCase, agentId, email.address(), stored);
    }

    /** Reads what the notetaker heard in one of the client's meetings and keeps the checked facts as a note on the case. */
    public Added add(String caseNumber, String agentId, UUID notetakerId) {
        RequestCase requestCase = cases.openCase(caseNumber, agentId);
        String meetingId = notetakerId.toString();
        Optional<CaseMeetingNote> existing = notes.findByCaseIdAndExternalMeetingIdAndRemovedAtIsNull(requestCase.id(), meetingId);
        if (existing.isPresent()) {
            return new Added(existing.get(), false);
        }
        if (!extractor.isEnabled()) {
            throw new MeetingNoteException.ModelOff();
        }
        NotetakerService.Heard heard = notetakers.heard(agentId, notetakerId);
        MeetingNotetaker notetaker = heard.notetaker();
        if (requestCase.clientRef() == null || !requestCase.clientRef().strip().equalsIgnoreCase(notetaker.clientId())) {
            throw new MeetingNoteException.NotClientMeeting();
        }
        MeetingFactChecks.Speakers speakers = new MeetingFactChecks.Speakers(heard.clientName());
        if (heard.speakers().stream().noneMatch(speakers::isClient)) {
            throw new MeetingNoteException.ClientNotHeard();
        }
        MeetingFacts facts = extractor.extract(requestCase.category(), pending(cases.get(caseNumber, agentId)), sentences(heard.lines()),
            speakers).orElseThrow(MeetingNoteException.Unreadable::new);
        Optional<CalendarEvent> event = event(requestCase, agentId, notetaker);
        MeetingNoteStore.Saved saved = store.add(caseNumber, agentId, new CaseMeetingNote.Meeting(meetingId, notetaker.eventId(),
            event.map(CalendarEvent::title).orElse(UNTITLED), event.map(CalendarEvent::start).orElse(notetaker.sentAt()),
            length(heard.lines()), null), facts, extractor.modelId());
        return new Added(saved.note(), saved.created());
    }

    public void remove(String caseNumber, String agentId, UUID noteId) {
        store.remove(caseNumber, agentId, noteId);
    }

    private Overview lookup(RequestCase requestCase, String agentId, String email, List<CaseMeetingNote> stored) {
        Instant now = clock.instant();
        Instant from = requestCase.createdAt().minus(LOOK_BACK_BEFORE_CASE);
        Instant to = now.plus(LOOK_AHEAD);
        List<CalendarEvent> events = List.of();
        String problem = null;
        try {
            events = calendar.events(sources.calendarAccessToken(agentId).orElse(null), email, from, to);
        } catch (MeetingSourceException e) {
            problem = sentence("Google Calendar: " + e.getMessage());
        }
        // A meeting that ended since the agent's meetings were last read is asked about first, so it is listed.
        notetakers.refresh(agentId);
        List<MeetingNotetaker> heard = notetakers.transcripts(agentId, requestCase.clientRef()).stream()
            .filter(n -> !n.sentAt().isBefore(from)).toList();
        Set<String> added = stored.stream().map(CaseMeetingNote::externalMeetingId).collect(Collectors.toSet());
        List<Candidate> candidates = new ArrayList<>();
        for (MeetingNotetaker n : heard) {
            Optional<CalendarEvent> event = events.stream().filter(e -> e.id().equals(n.eventId())).findFirst();
            candidates.add(new Candidate(n.id().toString(), event.map(CalendarEvent::title).orElse(UNTITLED),
                event.map(CalendarEvent::start).orElse(n.sentAt()), event.map(MeetingNoteService::seconds).orElse(null), true,
                added.contains(n.id().toString())));
        }
        Set<String> withTranscript = heard.stream().map(MeetingNotetaker::eventId).collect(Collectors.toSet());
        for (CalendarEvent event : events) {
            if (!event.start().isAfter(now) && !withTranscript.contains(event.id())) {
                candidates.add(new Candidate(null, event.title(), event.start(), seconds(event), false, false));
            }
        }
        candidates.sort(Comparator.comparing(Candidate::startedAt).reversed());
        NextMeeting next = events.stream().filter(e -> e.start().isAfter(now)).findFirst()
            .map(e -> new NextMeeting(e.title(), e.start())).orElse(null);
        LookupStatus status = problem == null ? LookupStatus.OK : notetakers.isEnabled() ? LookupStatus.PARTIAL : LookupStatus.UNAVAILABLE;
        return new Overview(stored, candidates, next, new Lookup(status, problem));
    }

    /** The Calendar event the notetaker was sent to, for its title and start; empty when the Calendar can't say. */
    private Optional<CalendarEvent> event(RequestCase requestCase, String agentId, MeetingNotetaker notetaker) {
        String email = clientEmail(requestCase).address();
        if (email == null) {
            return Optional.empty();
        }
        try {
            // The bot is sent from 15 minutes before the meeting starts, or during it.
            return calendar.events(sources.calendarAccessToken(agentId).orElse(null), email, notetaker.sentAt().minus(Duration.ofDays(1)),
                notetaker.sentAt().plus(Duration.ofHours(1))).stream().filter(e -> e.id().equals(notetaker.eventId())).findFirst();
        } catch (MeetingSourceException e) {
            return Optional.empty();
        }
    }

    /** The lines as the model reads them, earliest first, with the time each starts in the recording. */
    private static List<Sentence> sentences(List<Line> lines) {
        return lines.stream().filter(l -> l.text() != null && !l.text().isBlank()).sorted(Comparator.comparingDouble(Line::start))
            .map(l -> new Sentence(NotetakerTranscripts.speaker(l), l.text().strip(), (int) Math.max(0, l.start()))).toList();
    }

    /** How long the notetaker heard the meeting for: until the last line ends. */
    private static Integer length(List<Line> lines) {
        double end = lines.stream().mapToDouble(l -> Math.max(l.start(), l.end())).max().orElse(0);
        return end <= 0 ? null : (int) Math.ceil(end);
    }

    private static Integer seconds(CalendarEvent event) {
        return event.end() == null ? null : (int) Duration.between(event.start(), event.end()).toSeconds();
    }

    /** Source messages arrive with or without a full stop; each is shown as its own sentence. */
    private static String sentence(String text) {
        String trimmed = text.strip();
        return trimmed.endsWith(".") || trimmed.endsWith("!") || trimmed.endsWith("?") ? trimmed : trimmed + ".";
    }

    private ClientEmail clientEmail(RequestCase requestCase) {
        if (requestCase.clientEmail() != null && !requestCase.clientEmail().isBlank()) {
            return new ClientEmail(requestCase.clientEmail().strip(), null, null);
        }
        UUID clientId = clientId(requestCase.clientRef());
        if (clientId == null) {
            return new ClientEmail(null, LookupStatus.NO_CLIENT_EMAIL, "This case has no client email, so its meetings cannot be matched.");
        }
        // Only the profile: each Client Management read is authorized and audited on its own.
        try {
            return directory.myClient(clientId.toString()).map(ClientContact::email)
                .map(email -> new ClientEmail(email, null, null))
                .orElseGet(() -> new ClientEmail(null, LookupStatus.NO_CLIENT_EMAIL,
                    "Client Management shows no email for this client, so their meetings cannot be matched."));
        } catch (MailboxException.DirectoryUnavailable e) {
            return new ClientEmail(null, LookupStatus.UNAVAILABLE, "The client's email could not be read from Client Management. Try again shortly.");
        }
    }

    private static List<RequirementCode> pending(CaseDetail detail) {
        return detail.requirements().stream().filter(r -> r.status() == RequirementStatus.PENDING)
            .sorted(Comparator.comparingInt(CaseRequirement::position)).map(CaseRequirement::code).toList();
    }

    private static Overview empty(List<CaseMeetingNote> stored, LookupStatus status, String message) {
        return new Overview(stored, List.of(), null, new Lookup(status, message));
    }

    private static UUID clientId(String clientRef) {
        try {
            return clientRef == null ? null : UUID.fromString(clientRef.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private record ClientEmail(String address, LookupStatus status, String message) {
    }
}
