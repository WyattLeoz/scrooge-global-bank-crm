package com.scrooge.crm.meetingcopilot.infrastructure.google;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.context.ContextBudget;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Mocks the HTTP boundary with {@link MockRestServiceServer} and the Agent's stored connection with a
 * mocked {@link ConnectorConnectionService} - the real Google Calendar API is never called in the
 * automated suite, so CI does not depend on live third-party uptime or a non-expired token. An Agent's
 * calendar holds every client's events, so much of this proves invariant 3: only the client's own events
 * come back; the rest proves the connection used is the calling Agent's and failures are reported.
 */
class GoogleCalendarExternalContextAdapterTest {

    private static final Instant MEETING_START = Instant.parse("2026-01-15T09:00:00Z");
    private static final String CLIENT_EMAIL = "client@example.com";
    private static final UUID AGENT = UUID.randomUUID();
    private static final String EVENTS_URL = "https://www.googleapis.com/calendar/v3/calendars/primary/events";

    private final ConnectorConnectionService connections = mock(ConnectorConnectionService.class);
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    // The production defaults: 90 days back, 14 days ahead.
    private static final ContextBudget BUDGET = new ContextBudget(Duration.ofDays(90), Duration.ofDays(14), 12, 20_000);
    private final GoogleCalendarExternalContextAdapter adapter = new GoogleCalendarExternalContextAdapter(builder.build(), connections, BUDGET);

    @BeforeEach
    void theAgentHasConnectedCalendar() {
        when(connections.hasConnection(AGENT, ConnectorProvider.GOOGLE_CALENDAR)).thenReturn(true);
        when(connections.accessToken(AGENT, ConnectorProvider.GOOGLE_CALENDAR)).thenReturn("fake-access-token");
    }

    @Test
    void anAgentWhoHasNotConnectedCalendarIsNotOfferedItAndNothingIsRead() {
        UUID stranger = UUID.randomUUID();
        when(connections.hasConnection(stranger, ConnectorProvider.GOOGLE_CALENDAR)).thenReturn(false);
        when(connections.accessToken(stranger, ConnectorProvider.GOOGLE_CALENDAR))
                .thenThrow(new SourceUnavailableException(Reason.NOT_CONNECTED, "calendar is not connected"));

        assertThat(adapter.isAvailable(stranger)).isFalse();
        assertThatThrownBy(() -> adapter.gather(stranger, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NOT_CONNECTED));
        server.verify();
    }

    @Test
    void aClientWithoutAnAddressGetsNoNetworkCallAndNoCandidates() {
        assertThat(adapter.gather(AGENT, UUID.randomUUID(), "", MEETING_START)).isEmpty();
        assertThat(adapter.gather(AGENT, UUID.randomUUID(), null, MEETING_START)).isEmpty();
        server.verify();
    }

    @Test
    void readsThePrimaryCalendarWithTheCallingAgentsTokenAndMapsTheClientsEvents() {
        server.expect(requestTo(startsWith(EVENTS_URL)))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer fake-access-token"))
                .andRespond(withSuccess("""
                        {"items":[
                          {"id":"evt-1","summary":"Quarterly review","description":"Confirmed","htmlLink":"https://www.google.com/calendar/event?eid=abc",
                           "start":{"dateTime":"2026-01-15T10:00:00Z"},
                           "attendees":[{"email":"adviser@bank.test"},{"email":"Client@Example.com"}]}
                        ]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(adapter.isAvailable(AGENT)).isTrue();
        List<ContextCandidate> candidates = adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        assertThat(candidates).hasSize(1);
        ContextCandidate candidate = candidates.get(0);
        assertThat(candidate.sourceKind()).isEqualTo(SourceKind.CALENDAR_EVENT);
        assertThat(candidate.sourceRef()).isEqualTo("evt-1");
        // No end, no zone anywhere: the date and time are still there, in the offset the timestamp carries.
        assertThat(candidate.content())
                .isEqualTo("Quarterly review - Thu 15 Jan 2026, 10:00 UTC. Attendees: adviser@bank.test, Client@Example.com. Confirmed");
        assertThat(candidate.occurredAt()).isEqualTo(Instant.parse("2026-01-15T10:00:00Z"));
        // No account label is stored for this Agent here, so Google's own link is passed through, not a failure.
        assertThat(candidate.sourceUrl()).isEqualTo("https://www.google.com/calendar/event?eid=abc");
        verify(connections).accessToken(AGENT, ConnectorProvider.GOOGLE_CALENDAR);
        server.verify();
    }

    private void expectEventWithLink(String htmlLink) {
        server.expect(requestTo(startsWith(EVENTS_URL)))
                .andRespond(withSuccess("""
                        {"items":[
                          {"id":"evt-1","summary":"Quarterly review","htmlLink":%s,
                           "start":{"dateTime":"2026-01-15T10:00:00Z"},
                           "attendees":[{"email":"client@example.com"}]}
                        ]}
                        """.formatted(htmlLink == null ? "null" : "\"" + htmlLink + "\""), MediaType.APPLICATION_JSON));
    }

    @Test
    void anEventsLinkOpensTheAgentsOwnAccountNotTheBrowsersFirstAccount() {
        when(connections.accountLabel(AGENT, ConnectorProvider.GOOGLE_CALENDAR)).thenReturn(Optional.of("agent@example.com"));
        expectEventWithLink("https://www.google.com/calendar/event?eid=abc");

        assertThat(adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .extracting(ContextCandidate::sourceUrl)
                .containsExactly("https://www.google.com/calendar/event?eid=abc&authuser=agent%40example.com");
    }

    @Test
    void anEventLinkThatAlreadyNamesAnAccountIsNotChangedAndAMissingLinkStaysMissing() {
        when(connections.accountLabel(AGENT, ConnectorProvider.GOOGLE_CALENDAR)).thenReturn(Optional.of("agent@example.com"));
        expectEventWithLink("https://www.google.com/calendar/event?eid=abc&authuser=other%40example.com");
        assertThat(adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .extracting(ContextCandidate::sourceUrl)
                .containsExactly("https://www.google.com/calendar/event?eid=abc&authuser=other%40example.com");
        server.reset();

        expectEventWithLink(null);
        assertThat(adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .extracting(ContextCandidate::sourceUrl)
                .containsOnlyNulls();
    }

    @Test
    void linksNameOnlyTheCallingAgentsAccountNeverAnotherAgents() {
        UUID otherAgent = UUID.randomUUID();
        when(connections.accountLabel(AGENT, ConnectorProvider.GOOGLE_CALENDAR)).thenReturn(Optional.of("agent@example.com"));
        when(connections.accountLabel(otherAgent, ConnectorProvider.GOOGLE_CALENDAR)).thenReturn(Optional.of("someone-else@example.com"));
        expectEventWithLink("https://www.google.com/calendar/event?eid=abc");

        adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        verify(connections).accountLabel(AGENT, ConnectorProvider.GOOGLE_CALENDAR);
        verify(connections, never()).accountLabel(eq(otherAgent), any());
    }

    @Test
    void theSearchIsNarrowedToTheClientsAddress() {
        server.expect(request -> assertThat(URLDecoder.decode(request.getURI().toString(), StandardCharsets.UTF_8))
                        .contains("q=client@example.com"))
                .andRespond(withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));

        adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        server.verify();
    }

    @Test
    void theWindowIsTheBudgetsLookbackAndLookaheadAroundTheAnchorNotAFixedWeek() {
        // Anchor 2026-01-15T09:00Z: 90 days back is 2025-10-17, 14 days ahead is 2026-01-29. The old code asked for
        // only +-7 days, so a meeting two weeks out - or a Gmail thread three weeks old - was never requested.
        server.expect(request -> assertThat(URLDecoder.decode(request.getURI().toString(), StandardCharsets.UTF_8))
                        .contains("timeMin=2025-10-17T09:00:00Z")
                        .contains("timeMax=2026-01-29T09:00:00Z")
                        .contains("singleEvents=true")
                        .contains("orderBy=startTime"))
                .andRespond(withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));

        adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        server.verify();
    }

    /** The one event the client is in, as Google returns it, inside a calendar whose own zone is {@code calendarZone} (or none). */
    private ContextCandidate gatherOne(String calendarZone, String eventJson) {
        String zone = calendarZone == null ? "" : "\"timeZone\":\"" + calendarZone + "\",";
        server.expect(requestTo(startsWith(EVENTS_URL)))
                .andRespond(withSuccess("{" + zone + "\"items\":[" + eventJson + "]}", MediaType.APPLICATION_JSON));
        List<ContextCandidate> candidates = adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);
        server.reset();
        assertThat(candidates).hasSize(1);
        return candidates.get(0);
    }

    @Test
    void aTimedEventSaysItsDateStartEndAndZoneAndNamesTheOrganizerAndAttendees() {
        ContextCandidate candidate = gatherOne("Asia/Singapore", """
                {"id":"evt-9","summary":"Portfolio review","description":"Agenda: rebalancing.",
                 "start":{"dateTime":"2026-10-12T10:00:00+08:00","timeZone":"Asia/Singapore"},
                 "end":{"dateTime":"2026-10-12T11:00:00+08:00","timeZone":"Asia/Singapore"},
                 "organizer":{"email":"adviser@bank.test","displayName":"Adviser Lim"},
                 "attendees":[{"email":"client@example.com","displayName":"Amelia Tan"},{"email":"adviser@bank.test","displayName":"Adviser Lim"}]}
                """);

        assertThat(candidate.content()).isEqualTo(
                "Portfolio review - Mon 12 Oct 2026, 10:00-11:00 SGT. Organizer: Adviser Lim. Attendees: Amelia Tan, Adviser Lim. Agenda: rebalancing.");
        // The chip's title and the relevance-window timestamp are untouched by the richer content.
        assertThat(candidate.title()).isEqualTo("Portfolio review");
        assertThat(candidate.occurredAt()).isEqualTo(Instant.parse("2026-10-12T02:00:00Z"));
    }

    @Test
    void theZoneIsTheEventsOwnThenTheCalendarsThenTheTimestampsOffset() {
        String attendee = "\"attendees\":[{\"email\":\"client@example.com\"}]";

        // The event's own zone beats the calendar's: 10:00 in New York is shown as New York time.
        assertThat(gatherOne("Asia/Singapore", """
                {"id":"e1","summary":"Call","start":{"dateTime":"2026-10-12T10:00:00-04:00","timeZone":"America/New_York"},
                 "end":{"dateTime":"2026-10-12T11:00:00-04:00","timeZone":"America/New_York"},%s}""".formatted(attendee)).content())
                .startsWith("Call - Mon 12 Oct 2026, 10:00-11:00 EDT.");

        // No zone on the event: the calendar's.
        assertThat(gatherOne("Asia/Singapore", """
                {"id":"e2","summary":"Call","start":{"dateTime":"2026-10-12T10:00:00+08:00"},
                 "end":{"dateTime":"2026-10-12T11:00:00+08:00"},%s}""".formatted(attendee)).content())
                .startsWith("Call - Mon 12 Oct 2026, 10:00-11:00 SGT.");

        // A zone name this JVM does not know is skipped, not fatal.
        assertThat(gatherOne("Asia/Singapore", """
                {"id":"e3","summary":"Call","start":{"dateTime":"2026-10-12T10:00:00+08:00","timeZone":"Mars/Olympus"},
                 "end":{"dateTime":"2026-10-12T11:00:00+08:00"},%s}""".formatted(attendee)).content())
                .startsWith("Call - Mon 12 Oct 2026, 10:00-11:00 SGT.");

        // Neither: the fixed offset the timestamp carries, and plain UTC for Z.
        assertThat(gatherOne(null, """
                {"id":"e4","summary":"Call","start":{"dateTime":"2026-10-12T10:00:00+05:30"},
                 "end":{"dateTime":"2026-10-12T11:00:00+05:30"},%s}""".formatted(attendee)).content())
                .startsWith("Call - Mon 12 Oct 2026, 10:00-11:00 UTC+05:30.");
        assertThat(gatherOne(null, """
                {"id":"e5","summary":"Call","start":{"dateTime":"2026-10-12T10:00:00Z"},
                 "end":{"dateTime":"2026-10-12T11:00:00Z"},%s}""".formatted(attendee)).content())
                .startsWith("Call - Mon 12 Oct 2026, 10:00-11:00 UTC.");
    }

    @Test
    void anAllDayEventHasADateAndNoTimeAndAMultiDayOneShowsBothEnds() {
        String attendee = "\"attendees\":[{\"email\":\"client@example.com\"}]";

        // Google's end date is exclusive: an event on the 13th ends "on the 14th".
        assertThat(gatherOne(null, """
                {"id":"d1","summary":"Offsite","start":{"date":"2026-10-13"},"end":{"date":"2026-10-14"},%s}""".formatted(attendee)).content())
                .startsWith("Offsite - Tue 13 Oct 2026 (all day).");
        assertThat(gatherOne(null, """
                {"id":"d2","summary":"Conference","start":{"date":"2026-10-13"},"end":{"date":"2026-10-16"},%s}""".formatted(attendee)).content())
                .startsWith("Conference - Tue 13 Oct 2026 to Thu 15 Oct 2026 (all day).");

        // A timed event that crosses midnight names both days.
        assertThat(gatherOne("Asia/Singapore", """
                {"id":"d3","summary":"Flight","start":{"dateTime":"2026-10-12T22:00:00+08:00"},
                 "end":{"dateTime":"2026-10-13T02:00:00+08:00"},%s}""".formatted(attendee)).content())
                .startsWith("Flight - Mon 12 Oct 2026, 22:00 to Tue 13 Oct 2026, 02:00 SGT.");
    }

    @Test
    void aPersonWithNoDisplayNameIsNamedByAddressAndAMissingOrganizerOrAttendeeListIsLeftOut() {
        ContextCandidate noNames = gatherOne(null, """
                {"id":"n1","summary":"Focus","start":{"dateTime":"2026-10-12T10:00:00Z"},
                 "organizer":{"email":"client@example.com"}}""");
        assertThat(noNames.content()).isEqualTo("Focus - Mon 12 Oct 2026, 10:00 UTC. Organizer: client@example.com.");

        ContextCandidate noOrganizer = gatherOne(null, """
                {"id":"n2","summary":"Lunch","start":{"dateTime":"2026-10-12T10:00:00Z"},
                 "attendees":[{"email":"client@example.com","displayName":"Amelia Tan"}]}""");
        assertThat(noOrganizer.content()).isEqualTo("Lunch - Mon 12 Oct 2026, 10:00 UTC. Attendees: Amelia Tan.");
    }

    @Test
    void aLongAttendeeListNamesTheFirstTenAndCountsTheRest() {
        StringBuilder people = new StringBuilder("{\"email\":\"client@example.com\",\"displayName\":\"P0\"}");
        for (int i = 1; i < 12; i++) {
            people.append(",{\"email\":\"p").append(i).append("@example.com\",\"displayName\":\"P").append(i).append("\"}");
        }

        ContextCandidate candidate = gatherOne(null, """
                {"id":"big","summary":"Town hall","start":{"dateTime":"2026-10-12T10:00:00Z"},"attendees":[%s]}""".formatted(people));

        assertThat(candidate.content()).endsWith("Attendees: P0, P1, P2, P3, P4, P5, P6, P7, P8, P9 and 2 more.");
    }

    @Test
    void anEventTheClientIsNotAnAttendeeOrOrganiserOfIsDroppedEvenIfTheSearchReturnedIt() {
        server.expect(requestTo(startsWith(EVENTS_URL)))
                .andRespond(withSuccess("""
                        {"items":[
                          {"id":"organised-by-client","summary":"Client-organised","start":{"date":"2026-01-16"},
                           "organizer":{"email":"client@example.com"}},
                          {"id":"mentions-only","summary":"Lunch","description":"Ask about client@example.com later",
                           "start":{"dateTime":"2026-01-15T12:00:00Z"},"attendees":[{"email":"colleague@bank.test"}]},
                          {"id":"someone-elses","summary":"Other client","start":{"dateTime":"2026-01-15T14:00:00Z"},
                           "attendees":[{"email":"other@example.org"}]},
                          {"id":"no-people","summary":"Focus time","start":{"dateTime":"2026-01-15T15:00:00Z"}}
                        ]}
                        """, MediaType.APPLICATION_JSON));

        List<ContextCandidate> candidates = adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        // The search matched a description that merely names the client, and an unrelated event;
        // only the event the client is actually part of reaches the model.
        assertThat(candidates).extracting(ContextCandidate::sourceRef).containsExactly("organised-by-client");
        server.verify();
    }

    @Test
    void aConnectionThatNeedsReconnectingAndEveryProviderFailureAreReportedNotHidden() {
        when(connections.accessToken(AGENT, ConnectorProvider.GOOGLE_CALENDAR))
                .thenThrow(new SourceUnavailableException(Reason.NEEDS_REAUTH, "calendar needs reconnecting"));
        assertThatThrownBy(() -> adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NEEDS_REAUTH));

        // doReturn: the method is currently stubbed to throw, and when(...) would call it (and throw) while re-stubbing.
        doReturn("fake-access-token").when(connections).accessToken(AGENT, ConnectorProvider.GOOGLE_CALENDAR);
        server.expect(requestTo(startsWith(EVENTS_URL))).andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PERMISSION_MISSING));

        server.reset();
        server.expect(requestTo(startsWith(EVENTS_URL))).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PROVIDER_ERROR));
    }
}
