package com.scrooge.crm.clientrequest.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryChecks;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryException;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryService;
import com.scrooge.crm.clientrequest.domain.memory.MemoryDates;
import com.scrooge.crm.clientrequest.infrastructure.security.LocalSecurityConfig;
import java.time.LocalDate;
import java.util.List;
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
    static final String BODY = "{\"clientId\":\"c-1\",\"source\":\"DEBRIEF\",\"text\":\"Her son starts NS in January.\",\"meetingDate\":\"2026-10-30\"}";

    @MockitoBean
    com.scrooge.crm.clientrequest.infrastructure.security.StaffReadGuard staffReadGuard;

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    ClientMemoryService memory;

    @Test
    void needsAnAgent() {
        assertThat(mvc.post().uri(URI).contentType(MediaType.APPLICATION_JSON).content(BODY)).hasStatus(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(memory);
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
