package com.scrooge.crm.clientrequest.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService;
import com.scrooge.crm.clientrequest.infrastructure.security.LocalSecurityConfig;
import java.time.Instant;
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

@WebMvcTest(MeetingSourceController.class)
@Import({LocalSecurityConfig.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@ActiveProfiles("local")
class MeetingSourceControllerTest {

    @MockitoBean
    com.scrooge.crm.clientrequest.infrastructure.security.StaffReadGuard staffReadGuard;

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    MeetingSourceService sources;

    @Test
    void statusNeedsAnAgent() {
        assertThat(mvc.get().uri("/api/v1/mailbox/meeting-sources")).hasStatus(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(sources);
    }

    @Test
    void statusIsReadForTheCallingAgentOnly() {
        when(sources.sources("agent-1")).thenReturn(new MeetingSourceService.Sources(MeetingSourceService.CalendarState.CONNECTED,
            new MeetingSourceService.Fireflies(MeetingSourceService.FirefliesState.NOT_CONNECTED, null, null), false));

        var response = mvc.get().uri("/api/v1/mailbox/meeting-sources").header("X-Agent-Id", "agent-1");

        assertThat(response).hasStatus(HttpStatus.OK).bodyJson().extractingPath("$.calendar.state").isEqualTo("CONNECTED");
        assertThat(response).bodyJson().extractingPath("$.builtIn").isEqualTo(false);
    }

    @Test
    void statusSaysWhenBuiltInExampleMeetingsAreInUse() {
        when(sources.sources("agent-1")).thenReturn(new MeetingSourceService.Sources(MeetingSourceService.CalendarState.CONNECTED,
            new MeetingSourceService.Fireflies(MeetingSourceService.FirefliesState.CONNECTED, "rm@example.com", null), true));

        assertThat(mvc.get().uri("/api/v1/mailbox/meeting-sources").header("X-Agent-Id", "agent-1"))
            .hasStatus(HttpStatus.OK)
            .bodyJson().extractingPath("$.builtIn").isEqualTo(true);
    }

    @Test
    void aVerifiedKeyIsSavedAndNeverEchoed() {
        when(sources.connectFireflies("agent-1", "key-1")).thenReturn(new MeetingSourceService.Fireflies(
            MeetingSourceService.FirefliesState.CONNECTED, "agent@example.com", Instant.parse("2026-10-01T00:00:00Z")));

        var response = mvc.put().uri("/api/v1/mailbox/meeting-sources/fireflies").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"apiKey\":\"key-1\"}");

        assertThat(response).hasStatus(HttpStatus.OK).bodyJson().extractingPath("$.accountEmail").isEqualTo("agent@example.com");
        assertThat(response).bodyText().doesNotContain("key-1");
    }

    @Test
    void aBlankKeyIsABadRequest() {
        assertThat(mvc.put().uri("/api/v1/mailbox/meeting-sources/fireflies").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"apiKey\":\" \"}")).hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(sources);
    }

    @Test
    void aKeyFirefliesRefusesIsA422() {
        when(sources.connectFireflies(eq("agent-1"), eq("bad"))).thenThrow(new MeetingSourceException.Rejected("Fireflies did not accept that API key", null));

        assertThat(mvc.put().uri("/api/v1/mailbox/meeting-sources/fireflies").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"apiKey\":\"bad\"}")).hasStatus(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void firefliesBeingDownIsA503() {
        when(sources.connectFireflies(eq("agent-1"), eq("k"))).thenThrow(new MeetingSourceException.Unavailable("Fireflies could not be reached", null));

        assertThat(mvc.put().uri("/api/v1/mailbox/meeting-sources/fireflies").header("X-Agent-Id", "agent-1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"apiKey\":\"k\"}")).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void disconnectIsA204ForTheCallingAgent() {
        assertThat(mvc.delete().uri("/api/v1/mailbox/meeting-sources/fireflies").header("X-Agent-Id", "agent-1")).hasStatus(HttpStatus.NO_CONTENT);
        verify(sources).disconnectFireflies("agent-1");
    }
}