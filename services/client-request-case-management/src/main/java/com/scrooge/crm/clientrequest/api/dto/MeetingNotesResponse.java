package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.meetings.MeetingNoteService;
import java.time.Instant;
import java.util.List;

/** A case's stored meeting notes and, when asked for, the client's meetings found in the agent's Calendar and Fireflies. */
public record MeetingNotesResponse(List<MeetingNoteResponse> notes, List<Candidate> candidates, NextMeeting nextMeeting, Lookup lookup) {

    public record Candidate(String transcriptId, String title, Instant startedAt, Integer durationSeconds, boolean hasTranscript,
                            boolean alreadyAdded) {
    }

    public record NextMeeting(String title, Instant startsAt) {
    }

    public record Lookup(MeetingNoteService.LookupStatus status, String message) {
    }

    public static MeetingNotesResponse from(MeetingNoteService.Overview overview) {
        return new MeetingNotesResponse(
            overview.notes().stream().map(MeetingNoteResponse::from).toList(),
            overview.candidates().stream().map(c -> new Candidate(c.transcriptId(), c.title(), c.startedAt(), c.durationSeconds(),
                c.hasTranscript(), c.alreadyAdded())).toList(),
            overview.nextMeeting() == null ? null : new NextMeeting(overview.nextMeeting().title(), overview.nextMeeting().startsAt()),
            new Lookup(overview.lookup().status(), overview.lookup().message()));
    }
}