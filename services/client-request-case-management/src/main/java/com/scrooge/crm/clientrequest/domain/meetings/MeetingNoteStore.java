package com.scrooge.crm.clientrequest.domain.meetings;

import com.scrooge.crm.clientrequest.domain.CaseEventType;
import com.scrooge.crm.clientrequest.domain.CaseNotFoundException;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saves and removes meeting notes. Each write and its timeline and audit entry share one transaction;
 * the provider and model calls that produce a note happen before, without a database connection held.
 */
@Service
public class MeetingNoteStore {

    private static final int MAX_TITLE = 120;
    private static final DateTimeFormatter DAY =
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(ZoneId.of("Asia/Singapore"));

    private final CaseService cases;
    private final CaseMeetingNoteRepository notes;
    private final Clock clock;

    public MeetingNoteStore(CaseService cases, CaseMeetingNoteRepository notes, Clock clock) {
        this.cases = cases;
        this.notes = notes;
        this.clock = clock;
    }

    public record Saved(CaseMeetingNote note, boolean created) {
    }

    /** The existing note when this meeting is already on the case; otherwise saves a new one. */
    @Transactional
    public Saved add(String caseNumber, String agentId, CaseMeetingNote.Meeting meeting, MeetingFacts facts, String modelId) {
        RequestCase requestCase = cases.openCase(caseNumber, agentId);
        Optional<CaseMeetingNote> existing =
            notes.findByCaseIdAndExternalMeetingIdAndRemovedAtIsNull(requestCase.id(), meeting.externalId());
        if (existing.isPresent()) {
            return new Saved(existing.get(), false);
        }
        CaseMeetingNote saved = notes.save(new CaseMeetingNote(requestCase.id(), meeting, facts, modelId, agentId, clock.instant()));
        cases.recordMeetingEvent(requestCase, agentId, CaseEventType.MEETING_NOTE_ADDED, describe(meeting.title(), meeting.startedAt()) + " added");
        return new Saved(saved, true);
    }

    @Transactional
    public void remove(String caseNumber, String agentId, UUID noteId) {
        RequestCase requestCase = cases.openCase(caseNumber, agentId);
        CaseMeetingNote note = notes.findByIdAndCaseIdAndRemovedAtIsNull(noteId, requestCase.id())
            .orElseThrow(() -> new CaseNotFoundException(caseNumber));
        note.remove(clock.instant());
        cases.recordMeetingEvent(requestCase, agentId, CaseEventType.MEETING_NOTE_REMOVED, describe(note.title(), note.startedAt()) + " removed");
    }

    /**
     * How the timeline names a meeting: its title and date, never an id or a quote. The title is the one the
     * meeting has in the agent's Calendar; a long one is shortened.
     */
    static String describe(String title, Instant startedAt) {
        String name = title == null || title.isBlank() ? "" : " '" + abbreviate(title.strip()) + "'";
        return "Meeting" + name + " of " + DAY.format(startedAt);
    }

    private static String abbreviate(String title) {
        return title.length() <= MAX_TITLE ? title : title.substring(0, MAX_TITLE - 1).stripTrailing() + "…";
    }
}
