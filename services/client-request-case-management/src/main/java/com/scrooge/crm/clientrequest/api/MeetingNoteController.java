package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.api.dto.AddMeetingNoteRequest;
import com.scrooge.crm.clientrequest.api.dto.MeetingNoteResponse;
import com.scrooge.crm.clientrequest.api.dto.MeetingNotesResponse;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingNoteService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Meeting notes on a case. Anyone who may read the case sees its stored notes (an administrator read-only); only the
 * case's own agent can look for meetings, add a note or remove one, and not on a closed case.
 */
@RestController
@RequestMapping("/api/v1/cases/{caseNumber}/meetings")
public class MeetingNoteController {

    private final MeetingNoteService meetings;

    public MeetingNoteController(MeetingNoteService meetings) {
        this.meetings = meetings;
    }

    /** Stored notes; with {@code find=true} also the client's meetings from the agent's Calendar and Fireflies. Nothing is stored. */
    @GetMapping
    MeetingNotesResponse list(@PathVariable String caseNumber, @RequestParam(defaultValue = "false") boolean find, Authentication caller) {
        return MeetingNotesResponse.from(meetings.overview(caseNumber, caller.getName(), find));
    }

    /** 201 for a new note; 200 with the existing one when the meeting was already added. */
    @PostMapping
    ResponseEntity<MeetingNoteResponse> add(@PathVariable String caseNumber, @Valid @RequestBody AddMeetingNoteRequest request,
                                            Authentication caller) {
        MeetingNoteService.Added added = meetings.add(caseNumber, caller.getName(), request.firefliesTranscriptId().strip());
        return ResponseEntity.status(added.created() ? HttpStatus.CREATED : HttpStatus.OK).body(MeetingNoteResponse.from(added.note()));
    }

    @DeleteMapping("/{noteId}")
    ResponseEntity<Void> remove(@PathVariable String caseNumber, @PathVariable UUID noteId, Authentication caller) {
        meetings.remove(caseNumber, caller.getName(), noteId);
        return ResponseEntity.noContent().build();
    }
}