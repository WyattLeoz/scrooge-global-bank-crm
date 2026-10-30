package com.scrooge.crm.clientrequest.domain.meetings;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseRequirement;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.RequirementStatus;
import com.scrooge.crm.clientrequest.domain.context.ClientRecordsException;
import com.scrooge.crm.clientrequest.domain.context.ClientRecordsPort;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.CalendarEvent;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.Transcript;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.TranscriptSummary;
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
 * Meetings on a case: finding the client's meetings in the agent's Calendar and Fireflies (nothing is stored by looking),
 * and adding one. Adding reads that one transcript, has the model pick out case facts, checks them in code and stores only
 * what passed; the transcript is dropped. Not transactional: the provider and model calls happen without a database
 * connection held, and {@link MeetingNoteStore} writes the note and its timeline entry together.
 */
@Service
public class MeetingNoteService {

    static final Duration LOOK_BACK_BEFORE_CASE = Duration.ofDays(30);
    static final Duration LOOK_AHEAD = Duration.ofDays(14);

    private final CaseService cases;
    private final ClientRecordsPort records;
    private final MeetingSourceService sources;
    private final CalendarPort calendar;
    private final TranscriptPort transcripts;
    private final MeetingFactExtractor extractor;
    private final MeetingNoteStore store;
    private final CaseMeetingNoteRepository notes;
    private final Clock clock;

    public MeetingNoteService(CaseService cases, ClientRecordsPort records, MeetingSourceService sources, CalendarPort calendar,
                              TranscriptPort transcripts, MeetingFactExtractor extractor, MeetingNoteStore store,
                              CaseMeetingNoteRepository notes, Clock clock) {
        this.cases = cases;
        this.records = records;
        this.sources = sources;
        this.calendar = calendar;
        this.transcripts = transcripts;
        this.extractor = extractor;
        this.store = store;
        this.notes = notes;
        this.clock = clock;
    }

    public enum LookupStatus { NOT_RUN, OK, PARTIAL, UNAVAILABLE, NO_CLIENT_EMAIL, CASE_CLOSED, READ_ONLY }

    public record Lookup(LookupStatus status, String message) {
    }

    /** A past meeting with the client. {@code transcriptId} is null when only the Calendar knows of it. */
    public record Candidate(String transcriptId, String title, Instant startedAt, Integer durationSeconds, boolean hasTranscript,
                            boolean alreadyAdded) {
    }

    public record NextMeeting(String title, Instant startsAt) {
    }

    public record Overview(List<CaseMeetingNote> notes, List<Candidate> candidates, NextMeeting nextMeeting, Lookup lookup) {
    }

    public record Added(CaseMeetingNote note, boolean created) {
    }

    /** The case's stored notes, and with {@code find} the client's meetings from the agent's own Calendar and Fireflies. */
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

    /** Reads one of the client's recordings, keeps the checked facts as a note on the case, and drops the transcript. */
    public Added add(String caseNumber, String agentId, String transcriptId) {
        RequestCase requestCase = cases.openCase(caseNumber, agentId);
        Optional<CaseMeetingNote> existing = notes.findByCaseIdAndExternalMeetingIdAndRemovedAtIsNull(requestCase.id(), transcriptId);
        if (existing.isPresent()) {
            return new Added(existing.get(), false);
        }
        if (!extractor.isEnabled()) {
            throw new MeetingNoteException.ModelOff();
        }
        ClientEmail client = clientEmail(requestCase);
        if (client.address() == null) {
            throw new MeetingNoteException.NoClientEmail();
        }
        MeetingSourceService.FirefliesAccess access = sources.firefliesAccess(agentId);
        Transcript transcript = transcripts.transcript(access.key(), transcriptId);
        if (!includes(transcript, client.address())) {
            throw new MeetingNoteException.NotClientMeeting();
        }
        MeetingFactChecks.Speakers speakers = new MeetingFactChecks.Speakers(access.accountName(), access.accountEmail(),
            transcript.organizerEmail(), client.address());
        if (!speakers.isKnown()) {
            throw new MeetingNoteException.Unreadable();
        }
        MeetingFacts facts = extractor.extract(requestCase.category(), pending(cases.get(caseNumber, agentId)), transcript.sentences(), speakers)
            .orElseThrow(MeetingNoteException.Unreadable::new);
        TranscriptSummary summary = transcript.summary();
        MeetingNoteStore.Saved saved = store.add(caseNumber, agentId, new CaseMeetingNote.Meeting(summary.id(), summary.calendarEventId(),
            summary.title(), summary.startedAt(), summary.durationSeconds(), summary.url()), facts, extractor.modelId());
        return new Added(saved.note(), saved.created());
    }

    public void remove(String caseNumber, String agentId, UUID noteId) {
        store.remove(caseNumber, agentId, noteId);
    }

    private Overview lookup(RequestCase requestCase, String agentId, String email, List<CaseMeetingNote> stored) {
        Instant now = clock.instant();
        Instant from = requestCase.createdAt().minus(LOOK_BACK_BEFORE_CASE);
        Instant to = now.plus(LOOK_AHEAD);
        List<String> problems = new ArrayList<>();
        List<CalendarEvent> events = List.of();
        List<TranscriptSummary> found = List.of();
        boolean calendarOk = false;
        boolean firefliesOk = false;
        try {
            events = calendar.events(sources.calendarAccessToken(agentId).orElse(null), email, from, to);
            calendarOk = true;
        } catch (MeetingSourceException e) {
            problems.add(sentence("Google Calendar: " + e.getMessage()));
        }
        try {
            MeetingSourceService.FirefliesAccess access = sources.firefliesAccess(agentId);
            found = transcripts.transcripts(access.key(), email, from, now);
            firefliesOk = true;
        } catch (MeetingSourceException e) {
            problems.add(sentence("Fireflies: " + e.getMessage()));
        }
        Set<String> added = stored.stream().map(CaseMeetingNote::externalMeetingId).collect(Collectors.toSet());
        List<Candidate> candidates = new ArrayList<>();
        for (TranscriptSummary t : found) {
            candidates.add(new Candidate(t.id(), t.title(), t.startedAt(), t.durationSeconds(), true, added.contains(t.id())));
        }
        for (CalendarEvent event : events) {
            boolean past = !event.start().isAfter(now);
            if (past && found.stream().noneMatch(t -> MeetingMatching.sameMeeting(event, t))) {
                Integer seconds = event.end() == null ? null : (int) Duration.between(event.start(), event.end()).toSeconds();
                candidates.add(new Candidate(null, event.title(), event.start(), seconds, false, false));
            }
        }
        candidates.sort(Comparator.comparing(Candidate::startedAt).reversed());
        NextMeeting next = events.stream().filter(e -> e.start().isAfter(now)).findFirst()
            .map(e -> new NextMeeting(e.title(), e.start())).orElse(null);
        LookupStatus status = calendarOk && firefliesOk ? LookupStatus.OK : calendarOk || firefliesOk ? LookupStatus.PARTIAL : LookupStatus.UNAVAILABLE;
        return new Overview(stored, candidates, next, new Lookup(status, problems.isEmpty() ? null : String.join(" ", problems)));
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
        try {
            String email = records.load(clientId, clock.instant()).profile().email();
            return email == null || email.isBlank()
                ? new ClientEmail(null, LookupStatus.NO_CLIENT_EMAIL, "The client has no email on record, so their meetings cannot be matched.")
                : new ClientEmail(email.strip(), null, null);
        } catch (ClientRecordsException e) {
            return new ClientEmail(null, LookupStatus.UNAVAILABLE, "The client's email could not be read from Client Management. Try again shortly.");
        }
    }

    /** The recording lists the client, or the client organised it. */
    private static boolean includes(Transcript transcript, String clientEmail) {
        return transcript.participants().stream().anyMatch(p -> p.strip().equalsIgnoreCase(clientEmail))
            || (transcript.organizerEmail() != null && transcript.organizerEmail().strip().equalsIgnoreCase(clientEmail));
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