package com.scrooge.crm.clientrequest.infrastructure.meetings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.AgendaEvent;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.CalendarEvent;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException;
import com.scrooge.crm.clientrequest.infrastructure.config.MeetingsProperties;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GoogleCalendarAdapterTest {

    static final String CLIENT = "jane.tan@example.com";
    static final Instant FROM = Instant.parse("2026-09-01T00:00:00Z");
    static final Instant TO = Instant.parse("2026-10-15T00:00:00Z");

    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final GoogleCalendarAdapter adapter = new GoogleCalendarAdapter(builder.build(), new MeetingsProperties(null, null, "https://cal.test"));

    @Test
    void onlyEventsThatListTheClientAsAnAttendeeAreKeptEarliestFirst() {
        server.expect(requestTo(startsWith("https://cal.test/calendar/v3/calendars/primary/events")))
            .andExpect(queryParam("q", CLIENT))
            .andExpect(queryParam("singleEvents", "true"))
            .andExpect(queryParam("orderBy", "startTime"))
            .andExpect(queryParam("maxResults", "20"))
            .andExpect(header("Authorization", "Bearer token-1"))
            .andRespond(withSuccess("""
                {"items":[
                  {"id":"late","summary":"Follow-up","start":{"dateTime":"2026-10-10T03:00:00Z"},"end":{"dateTime":"2026-10-10T03:30:00Z"},
                   "attendees":[{"email":"Jane.Tan@Example.com"}]},
                  {"id":"other","summary":"Team sync","start":{"dateTime":"2026-10-09T03:00:00Z"},
                   "attendees":[{"email":"someone.else@example.com"}]},
                  {"id":"cancelled","summary":"Dropped","status":"cancelled","start":{"dateTime":"2026-10-08T03:00:00Z"},
                   "attendees":[{"email":"jane.tan@example.com"}]},
                  {"id":"early","summary":"Card review","start":{"dateTime":"2026-10-03T10:00:00+08:00"},
                   "attendees":[{"email":"jane.tan@example.com"}]},
                  {"id":"noattendees","summary":"Solo","start":{"dateTime":"2026-10-02T03:00:00Z"}}
                ]}""", MediaType.APPLICATION_JSON));

        List<CalendarEvent> events = adapter.events("token-1", CLIENT, FROM, TO);

        assertThat(events).extracting(CalendarEvent::id).containsExactly("early", "late");
        assertThat(events.getFirst().start()).isEqualTo(Instant.parse("2026-10-03T02:00:00Z"));
    }

    @Test
    void theAgendaIsOneReadOfTheWindowKeepingEventsWithAnyOfTheClients() {
        server.expect(requestTo(startsWith("https://cal.test/calendar/v3/calendars/primary/events")))
            .andExpect(request -> assertThat(request.getURI().getQuery()).doesNotContain("q="))
            .andExpect(queryParam("maxResults", "100"))
            .andExpect(header("Authorization", "Bearer token-1"))
            .andRespond(withSuccess("""
                {"items":[
                  {"id":"both","summary":"Family review","start":{"dateTime":"2026-10-10T03:00:00Z"},"end":{"dateTime":"2026-10-10T04:00:00Z"},
                   "attendees":[{"email":"Jane.Tan@Example.com"},{"email":"bala.kumar@example.com"},{"email":"rm@example.com"}]},
                  {"id":"team","summary":"Team sync","start":{"dateTime":"2026-10-09T03:00:00Z"},
                   "attendees":[{"email":"someone.else@example.com"}]},
                  {"id":"cancelled","summary":"Dropped","status":"cancelled","start":{"dateTime":"2026-10-08T03:00:00Z"},
                   "attendees":[{"email":"jane.tan@example.com"}]},
                  {"id":"early","summary":"Card review","start":{"dateTime":"2026-10-03T10:00:00+08:00"},
                   "attendees":[{"email":"bala.kumar@example.com"}]}
                ]}""", MediaType.APPLICATION_JSON));

        List<AgendaEvent> agenda = adapter.agenda("token-1", Set.of("jane.tan@example.com", "bala.kumar@example.com"), FROM, TO);

        assertThat(agenda).extracting(AgendaEvent::id).containsExactly("early", "both");
        assertThat(agenda.getLast().clientEmails()).containsExactlyInAnyOrder("jane.tan@example.com", "bala.kumar@example.com");
        assertThat(agenda.getLast().title()).isEqualTo("Family review");
    }

    @Test
    void onlyAGoogleMeetLinkIsTakenFromAnEvent() {
        server.expect(requestTo(startsWith("https://cal.test/"))).andRespond(withSuccess("""
            {"items":[
              {"id":"hangout","start":{"dateTime":"2026-10-03T02:00:00Z"},"attendees":[{"email":"jane.tan@example.com"}],
               "hangoutLink":"https://meet.google.com/abc-defg-hij"},
              {"id":"conference","start":{"dateTime":"2026-10-04T02:00:00Z"},"attendees":[{"email":"jane.tan@example.com"}],
               "conferenceData":{"entryPoints":[{"entryPointType":"phone","uri":"tel:+65-6000-0000"},
                 {"entryPointType":"video","uri":"https://meet.google.com/klm-nopq-rst"}]}},
              {"id":"zoom","start":{"dateTime":"2026-10-05T02:00:00Z"},"attendees":[{"email":"jane.tan@example.com"}],
               "conferenceData":{"entryPoints":[{"entryPointType":"video","uri":"https://zoom.us/j/123456789"}]}},
              {"id":"lookalike","start":{"dateTime":"2026-10-06T02:00:00Z"},"attendees":[{"email":"jane.tan@example.com"}],
               "hangoutLink":"https://meet.google.com.example.net/abc-defg-hij"},
              {"id":"room","start":{"dateTime":"2026-10-07T02:00:00Z"},"attendees":[{"email":"jane.tan@example.com"}]}
            ]}""", MediaType.APPLICATION_JSON));

        List<AgendaEvent> agenda = adapter.agenda("token-1", Set.of(CLIENT), FROM, TO);

        assertThat(agenda).extracting(AgendaEvent::meetUrl).containsExactly("https://meet.google.com/abc-defg-hij",
            "https://meet.google.com/klm-nopq-rst", null, null, null);
    }

    @Test
    void anAllDayEventStartsAtMidnightUtc() {
        server.expect(requestTo(startsWith("https://cal.test/"))).andRespond(withSuccess("""
            {"items":[{"id":"day","summary":"Branch visit","start":{"date":"2026-10-12"},"attendees":[{"email":"jane.tan@example.com"}]}]}""",
            MediaType.APPLICATION_JSON));

        assertThat(adapter.events("t", CLIENT, FROM, TO).getFirst().start()).isEqualTo(Instant.parse("2026-10-12T00:00:00Z"));
    }

    @Test
    void aRefusedPermissionAsksTheAgentToReconnect() {
        server.expect(requestTo(startsWith("https://cal.test/"))).andRespond(withStatus(HttpStatus.FORBIDDEN)
            .contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"errors\":[{\"reason\":\"insufficientPermissions\"}]}}"));

        assertThatThrownBy(() -> adapter.events("t", CLIENT, FROM, TO)).isInstanceOf(MeetingSourceException.NotConnected.class);
    }

    @Test
    void aDisabledCalendarApiIsUnavailableNotAReconnect() {
        server.expect(requestTo(startsWith("https://cal.test/"))).andRespond(withStatus(HttpStatus.FORBIDDEN)
            .contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"details\":[{\"reason\":\"SERVICE_DISABLED\"}]}}"));

        assertThatThrownBy(() -> adapter.events("t", CLIENT, FROM, TO)).isInstanceOf(MeetingSourceException.Unavailable.class)
            .hasMessageContaining("not enabled");
    }

    @Test
    void anyOtherRefusalIsUnavailableNotAReconnect() {
        server.expect(requestTo(startsWith("https://cal.test/"))).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> adapter.events("t", CLIENT, FROM, TO)).isInstanceOf(MeetingSourceException.Unavailable.class);
    }

    @Test
    void aServerErrorIsUnavailable() {
        server.expect(requestTo(startsWith("https://cal.test/"))).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> adapter.events("t", CLIENT, FROM, TO)).isInstanceOf(MeetingSourceException.Unavailable.class);
    }
}