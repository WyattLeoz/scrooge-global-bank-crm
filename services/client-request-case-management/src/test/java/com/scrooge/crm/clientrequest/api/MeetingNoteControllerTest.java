package com.scrooge.crm.clientrequest.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientrequest.domain.CaseLockedException;
import com.scrooge.crm.clientrequest.domain.CaseNotFoundException;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNote;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingFacts;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingNoteException;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingNoteService;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerException;
import com.scrooge.crm.clientrequest.infrastructure.security.LocalSecurityConfig;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(MeetingNoteController.class)
@Import({LocalSecurityConfig.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@ActiveProfiles("local")
class MeetingNoteControllerTest {

    @MockitoBean
    com.scrooge.crm.clientrequest.infrastructure.security.StaffReadGuard staffReadGuard;

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    MeetingNoteService meetings;

    static final UUID HEARD = UUID.fromString("0d6f8c1a-2b3e-4f5a-9c7d-1e2f3a4b5c6d");
    static final String BODY = "{\"transcriptId\":\"" + HEARD + "\"}";

    private static CaseMeetingNote note() {
        return new CaseMeetingNote(UUID.randomUUID(), new CaseMeetingNote.Meeting("t1", null, "Card call", Instant.parse("2026-10-08T02:00:00Z"), 300, null),
            new MeetingFacts("Card with client.", List.of(), List.of(), List.of(), List.of()), "model-1", "agent-1", Instant.parse("2026-10-09T02:00:00Z"));
    }

    @Test
    void listNeedsAnAgent() {
        assertThat(mvc.get().uri("/api/v1/cases/CASE-1/meetings")).hasStatus(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(meetings);
    }

    @Test
    void listReturnsStoredNotesAndTheLookup() {
        when(meetings.overview("CASE-1", "agent-1", true)).thenReturn(new MeetingNoteService.Overview(List.of(note()), List.of(), null,
            new MeetingNoteService.Lookup(MeetingNoteService.LookupStatus.OK, null)));

        var response = mvc.get().uri("/api/v1/cases/CASE-1/meetings?find=true").header("X-Agent-Id", "agent-1");

        assertThat(response).hasStatus(HttpStatus.OK).bodyJson().extractingPath("$.lookup.status").isEqualTo("OK");
        assertThat(response).bodyJson().extractingPath("$.notes[0].summary").isEqualTo("Card with client.");
    }

    @Test
    void aNewNoteIs201AndAnExistingOneIs200() {
        when(meetings.add("CASE-1", "agent-1", HEARD)).thenReturn(new MeetingNoteService.Added(note(), true));
        when(meetings.add("CASE-2", "agent-1", HEARD)).thenReturn(new MeetingNoteService.Added(note(), false));

        assertThat(mvc.post().uri("/api/v1/cases/CASE-1/meetings").header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .hasStatus(HttpStatus.CREATED);
        assertThat(mvc.post().uri("/api/v1/cases/CASE-2/meetings").header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .hasStatus(HttpStatus.OK);
    }

    @Test
    void aClosedCaseIs409() {
        when(meetings.add(eq("CASE-1"), eq("agent-1"), eq(HEARD))).thenThrow(new CaseLockedException("CASE-1", CaseStatus.COMPLETED));

        assertThat(mvc.post().uri("/api/v1/cases/CASE-1/meetings").header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void theModelBeingOffIs409AndAnUnreadableMeetingIs422() {
        when(meetings.add("CASE-1", "agent-1", HEARD)).thenThrow(new MeetingNoteException.ModelOff());
        when(meetings.add("CASE-2", "agent-1", HEARD)).thenThrow(new MeetingNoteException.Unreadable());

        assertThat(mvc.post().uri("/api/v1/cases/CASE-1/meetings").header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .hasStatus(HttpStatus.CONFLICT);
        assertThat(mvc.post().uri("/api/v1/cases/CASE-2/meetings").header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .hasStatus(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void aTranscriptTheNotetakerHasDeletedIs409AndAnIdThatIsNotOneIs400() {
        when(meetings.add("CASE-1", "agent-1", HEARD)).thenThrow(new NotetakerException.NoTranscript("The notetaker's transcript has been deleted."));

        assertThat(mvc.post().uri("/api/v1/cases/CASE-1/meetings").header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .hasStatus(HttpStatus.CONFLICT);
        assertThat(mvc.post().uri("/api/v1/cases/CASE-1/meetings").header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"transcriptId\":\"t1\"}")).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void anotherAgentsCaseIs404() {
        when(meetings.add("CASE-9", "agent-2", HEARD)).thenThrow(new CaseNotFoundException("CASE-9"));

        assertThat(mvc.post().uri("/api/v1/cases/CASE-9/meetings").header("X-Agent-Id", "agent-2").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void removeIs204ForTheCallingAgent() {
        UUID id = UUID.randomUUID();

        assertThat(mvc.delete().uri("/api/v1/cases/CASE-1/meetings/" + id).header("X-Agent-Id", "agent-1")).hasStatus(HttpStatus.NO_CONTENT);
        verify(meetings).remove("CASE-1", "agent-1", id);
    }
}