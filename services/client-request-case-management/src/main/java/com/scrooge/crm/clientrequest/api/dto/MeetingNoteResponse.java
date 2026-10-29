package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNote;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingFacts;
import com.scrooge.crm.clientrequest.domain.meetings.StatementType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One stored meeting note: the checked facts, never the transcript. */
public record MeetingNoteResponse(
    UUID id,
    String provider,
    String title,
    Instant startedAt,
    Integer durationSeconds,
    String sourceUrl,
    String summary,
    List<Statement> statements,
    List<String> amounts,
    List<String> agentCommitments,
    List<String> followUps,
    String addedBy,
    Instant addedAt
) {

    public record Statement(StatementType type, String quote, int atSeconds) {
    }

    public static MeetingNoteResponse from(CaseMeetingNote note) {
        MeetingFacts facts = note.facts();
        return new MeetingNoteResponse(note.id(), note.provider(), note.title(), note.startedAt(), note.durationSeconds(),
            note.sourceUrl(), note.summary(),
            facts.statements().stream().map(s -> new Statement(s.type(), s.quote(), s.atSeconds())).toList(),
            facts.amounts(), facts.agentCommitments(), facts.followUps(), note.addedBy(), note.addedAt());
    }
}