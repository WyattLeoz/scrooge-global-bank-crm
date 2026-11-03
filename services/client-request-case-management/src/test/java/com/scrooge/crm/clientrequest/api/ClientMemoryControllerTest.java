package com.scrooge.crm.clientrequest.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientrequest.domain.CaseAccessDeniedException;
import com.scrooge.crm.clientrequest.domain.memory.ClientAgendaService;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryChecks;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryException;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryService;
import com.scrooge.crm.clientrequest.domain.memory.MeetingDebrief;
import com.scrooge.crm.clientrequest.domain.memory.MemoryDates;
import com.scrooge.crm.clientrequest.domain.notetaker.MeetingNotetaker;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerException;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerService;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerView;
import com.scrooge.crm.clientrequest.infrastructure.security.LocalSecurityConfig;
import java.time.Instant;
import java.time.LocalDate;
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

@WebMvcTest(ClientMemoryController.class)
@Import({LocalSecurityConfig.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@ActiveProfiles("local")
class ClientMemoryControllerTest {

    static final String URI = "/api/v1/mailbox/client-memory/readings";
    static final String NOTETAKERS = "/api/v1/mailbox/client-memory/notetakers";
    static final String BODY = "{\"clientId\":\"c-1\",\"source\":\"DEBRIEF\",\"text\":\"Her son starts NS in January.\",\"meetingDate\":\"2026-10-30\"}";

    @MockitoBean
    com.scrooge.crm.clientrequest.infrastructure.security.StaffReadGuard staffReadGuard;

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    ClientMemoryService memory;

    @MockitoBean
    ClientAgendaService agenda;

    @MockitoBean
    NotetakerService notetakers;

    @Test
    void needsAnAgent() {
        assertThat(mvc.post().uri(URI).contentType(MediaType.APPLICATION_JSON).content(BODY)).hasStatus(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(memory);
    }

    @Test
    void theAgentsMeetingsWithTheirClientsComeFromTheirOwnCalendar() {
        when(agenda.agenda("agent-1")).thenReturn(new ClientAgendaService.Agenda(ClientAgendaService.CalendarStatus.OK, null, false,
            List.of(new ClientAgendaService.Meeting("evt-1", "Portfolio review", Instant.parse("2026-11-02T02:00:00Z"),
                Instant.parse("2026-11-02T02:45:00Z"), "c-1", "Amelia Tan", false, null)),
            List.of(new ClientAgendaService.Meeting("evt-0", "Catch-up call", Instant.parse("2026-10-31T06:00:00Z"),
                Instant.parse("2026-10-31T07:00:00Z"), "c-2", "Kenji Watanabe", false, null))));

        var response = mvc.get().uri("/api/v1/mailbox/client-memory/meetings").header("X-Agent-Id", "agent-1");

        assertThat(response).hasStatus(HttpStatus.OK);
        assertThat(response).bodyJson().extractingPath("$.calendar").isEqualTo("OK");
        assertThat(response).bodyJson().extractingPath("$.upcoming[0].clientName").isEqualTo("Amelia Tan");
        assertThat(response).bodyJson().extractingPath("$.upcoming[0].startsAt").isEqualTo("2026-11-02T02:00:00Z");
        assertThat(response).bodyJson().extractingPath("$.toDebrief[0].eventId").isEqualTo("evt-0");
        assertThat(response).bodyJson().doesNotHavePath("$.upcoming[0].ends");
        assertThat(mvc.get().uri("/api/v1/mailbox/client-memory/meetings")).hasStatus(HttpStatus.UNAUTHORIZED);
        verify(notetakers, atLeastOnce()).refresh("agent-1");
    }

    @Test
    void theAgentSendsTheNotetakerOnceTheyConfirmTheClientAgreed() {
        UUID id = UUID.randomUUID();
        when(notetakers.send("agent-1", "evt-1", "c-1", true)).thenReturn(new NotetakerView(id, MeetingNotetaker.Status.JOINING, false, null));

        var sent = mvc.post().uri(NOTETAKERS).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"eventId\":\"evt-1\",\"clientId\":\" c-1 \",\"clientAgreed\":true}");

        assertThat(sent).hasStatus(HttpStatus.CREATED);
        assertThat(sent).bodyJson().extractingPath("$.id").isEqualTo(id.toString());
        assertThat(sent).bodyJson().extractingPath("$.status").isEqualTo("JOINING");
        assertThat(sent).bodyJson().extractingPath("$.transcript").isEqualTo(false);
    }

    @Test
    void sendingTheNotetakerNeedsAnAgentAndAnAnswerAboutConsent() {
        assertThat(mvc.post().uri(NOTETAKERS).contentType(MediaType.APPLICATION_JSON)
            .content("{\"eventId\":\"evt-1\",\"clientId\":\"c-1\",\"clientAgreed\":true}")).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.post().uri(NOTETAKERS).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"eventId\":\"evt-1\",\"clientId\":\"c-1\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.post().uri(NOTETAKERS).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"clientId\":\"c-1\",\"clientAgreed\":true}")).hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(notetakers);
    }

    @Test
    void whyTheNotetakerCannotBeSentIsSaid() {
        String body = "{\"eventId\":\"evt-1\",\"clientId\":\"c-1\",\"clientAgreed\":true}";
        when(notetakers.send(any(), any(), any(), anyBoolean()))
            .thenThrow(new NotetakerException.NotOffered("The notetaker joins Google Meet calls, and this meeting has no Meet link."))
            .thenThrow(new NotetakerException.Busy("A notetaker is already in this call."))
            .thenThrow(new NotetakerException.Off())
            .thenThrow(new NotetakerException.Unavailable(null));

        assertThat(mvc.post().uri(NOTETAKERS).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(body))
            .hasStatus(HttpStatus.UNPROCESSABLE_ENTITY).bodyJson().extractingPath("$.detail").asString().contains("no Meet link");
        assertThat(mvc.post().uri(NOTETAKERS).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(body))
            .hasStatus(HttpStatus.CONFLICT).bodyJson().extractingPath("$.type").asString().endsWith("notetaker-busy");
        assertThat(mvc.post().uri(NOTETAKERS).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(body))
            .hasStatus(HttpStatus.CONFLICT).bodyJson().extractingPath("$.type").asString().endsWith("notetaker-off");
        assertThat(mvc.post().uri(NOTETAKERS).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(body))
            .hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void theAgentTakesTheNotetakerOutOfTheCall() {
        UUID id = UUID.randomUUID();

        assertThat(mvc.delete().uri(NOTETAKERS + "/" + id).header("X-Agent-Id", "agent-1")).hasStatus(HttpStatus.NO_CONTENT);
        verify(notetakers).stop("agent-1", id);

        doThrow(new NotetakerException.NotFound()).when(notetakers).stop("agent-2", id);
        assertThat(mvc.delete().uri(NOTETAKERS + "/" + id).header("X-Agent-Id", "agent-2")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.delete().uri(NOTETAKERS + "/not-a-uuid").header("X-Agent-Id", "agent-1")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.delete().uri(NOTETAKERS + "/" + id)).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void theTranscriptComesWithItsSpeakersAndTheAgentWhenClear() {
        UUID id = UUID.randomUUID();
        when(notetakers.transcript("agent-1", id)).thenReturn(new NotetakerService.Transcript(id, "c-1",
            "WEBVTT\n\n00:00:01.000 --> 00:00:03.500\n<v Wei Ming>Thanks for making time.\n", List.of("Wei Ming", "Amelia"), "Wei Ming"));

        var transcript = mvc.get().uri(NOTETAKERS + "/" + id + "/transcript").header("X-Agent-Id", "agent-1");

        assertThat(transcript).hasStatus(HttpStatus.OK);
        assertThat(transcript).bodyJson().extractingPath("$.clientId").isEqualTo("c-1");
        assertThat(transcript).bodyJson().extractingPath("$.text").asString().startsWith("WEBVTT");
        assertThat(transcript).bodyJson().extractingPath("$.speakers[1]").isEqualTo("Amelia");
        assertThat(transcript).bodyJson().extractingPath("$.agentSpeaker").isEqualTo("Wei Ming");

        when(notetakers.transcript("agent-1", id)).thenThrow(new NotetakerException.NoTranscript("The notetaker's transcript has been deleted."));
        assertThat(mvc.get().uri(NOTETAKERS + "/" + id + "/transcript").header("X-Agent-Id", "agent-1"))
            .hasStatus(HttpStatus.CONFLICT).bodyJson().extractingPath("$.detail").asString().contains("deleted");
        when(notetakers.transcript("agent-2", id)).thenThrow(new CaseAccessDeniedException("agent-2", "c-1"));
        assertThat(mvc.get().uri(NOTETAKERS + "/" + id + "/transcript").header("X-Agent-Id", "agent-2"))
            .hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void theAgentsAnswerToADebriefPromptIsRecorded() {
        String uri = "/api/v1/mailbox/client-memory/meetings/debriefs";

        assertThat(mvc.post().uri(uri).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"eventId\":\"evt-0\",\"clientId\":\" c-2 \",\"outcome\":\"DISMISSED\"}")).hasStatus(HttpStatus.NO_CONTENT);
        verify(agenda).record("agent-1", "evt-0", "c-2", MeetingDebrief.Outcome.DISMISSED);
        verify(notetakers).release("agent-1", "evt-0");

        assertThat(mvc.post().uri(uri).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"eventId\":\"evt-0\",\"clientId\":\"c-2\",\"outcome\":\"LATER\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.post().uri(uri).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"clientId\":\"c-2\",\"outcome\":\"DEBRIEFED\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON)
            .content("{\"eventId\":\"evt-0\",\"clientId\":\"c-2\",\"outcome\":\"DEBRIEFED\"}")).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void returnsTheMomentsAndPromisesWithIsoDates() {
        when(memory.read(eq("agent-1"), eq("c-1"), eq(ClientMemoryService.Source.DEBRIEF), any(), isNull(), eq(LocalDate.of(2026, 10, 30))))
            .thenReturn(new ClientMemoryService.Reading("c-1", LocalDate.of(2026, 10, 30), List.of(), null, false,
                List.of(new ClientMemoryChecks.Moment("FAMILY", "Son starts NS", "son starts NS in January", null,
                    LocalDate.of(2027, 1, 1), MemoryDates.Precision.MONTH, LocalDate.of(2026, 12, 18))),
                List.of(), List.of(new ClientMemoryChecks.Issue(com.scrooge.crm.clientrequest.domain.RequestCategory.TRANSACTION_DISPUTE,
                    "Charged twice at Lazada", "Lazada charged me twice", 75)), "nova-lite"));

        var response = mvc.post().uri(URI).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(BODY);

        assertThat(response).hasStatus(HttpStatus.OK);
        assertThat(response).bodyJson().extractingPath("$.moments[0].happensOn").isEqualTo("2027-01-01");
        assertThat(response).bodyJson().extractingPath("$.moments[0].precision").isEqualTo("MONTH");
        assertThat(response).bodyJson().extractingPath("$.moments[0].remindOn").isEqualTo("2026-12-18");
        assertThat(response).bodyJson().extractingPath("$.meetingDate").isEqualTo("2026-10-30");
        assertThat(response).bodyJson().extractingPath("$.issues[0].category").isEqualTo("TRANSACTION_DISPUTE");
        assertThat(response).bodyJson().extractingPath("$.issues[0].atSeconds").isEqualTo(75);
    }

    @Test
    void anUnknownSourceOrMissingTextIs400() {
        assertThat(mvc.post().uri(URI).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"clientId\":\"c-1\",\"source\":\"AUDIO\",\"text\":\"Hello there\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.post().uri(URI).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"clientId\":\"c-1\",\"source\":\"DEBRIEF\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(memory);
    }

    @Test
    void theModelBeingOffIs409() {
        when(memory.read(any(), any(), any(), any(), any(), any())).thenThrow(new ClientMemoryException.ModelOff());

        assertThat(mvc.post().uri(URI).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .hasStatus(HttpStatus.CONFLICT).bodyJson().extractingPath("$.detail").asString().contains("needs the AI model");
    }

    @Test
    void saysWhatIsSwitchedOnAndHandsOutASpeechAddress() {
        when(memory.options()).thenReturn(new ClientMemoryService.Options(true, true));
        when(memory.listen("agent-1", "c-1")).thenReturn(new com.scrooge.crm.clientrequest.domain.memory.SpeechToTextPort.LiveSession(
            "wss://transcribestreaming.example:8443/x", "en-GB", 16_000, java.time.Instant.parse("2026-10-31T09:35:00Z")));

        assertThat(mvc.get().uri("/api/v1/mailbox/client-memory").header("X-Agent-Id", "agent-1"))
            .hasStatus(HttpStatus.OK).bodyJson().extractingPath("$.speaking").isEqualTo(true);
        var started = mvc.post().uri("/api/v1/mailbox/client-memory/speech-sessions").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\" c-1 \"}");
        assertThat(started).hasStatus(HttpStatus.CREATED).bodyJson().extractingPath("$.sampleRate").isEqualTo(16_000);
        assertThat(started).bodyJson().extractingPath("$.url").isEqualTo("wss://transcribestreaming.example:8443/x");
    }

    @Test
    void speakingSwitchedOffIs409() {
        when(memory.listen(any(), any())).thenThrow(new ClientMemoryException.SpeechOff());

        assertThat(mvc.post().uri("/api/v1/mailbox/client-memory/speech-sessions").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\"c-1\"}"))
            .hasStatus(HttpStatus.CONFLICT).bodyJson().extractingPath("$.type").asString().endsWith("client-memory-speech-off");
    }
}
