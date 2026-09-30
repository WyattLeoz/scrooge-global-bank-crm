package com.scrooge.crm.meetingcopilot.infrastructure.google;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.infrastructure.config.CalendarProperties;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Mocks the HTTP boundary with {@link MockRestServiceServer} - the real
 * Google Calendar API is never called in the automated suite, matching the
 * stub-then-real pattern's reasoning (Phase 0 decision 2) that CI must not
 * depend on live third-party uptime or a non-expired token.
 */
class GoogleCalendarExternalContextAdapterTest {

    private static final Instant MEETING_START = Instant.parse("2026-01-15T09:00:00Z");

    @Test
    void disabledMeansNoNetworkCallAndNoCandidates() {
        CalendarProperties properties = new CalendarProperties(false, "client-id", "client-secret", "refresh-token", "primary");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        GoogleCalendarExternalContextAdapter adapter = new GoogleCalendarExternalContextAdapter(builder, properties);

        List<ContextCandidate> candidates = adapter.gather(UUID.randomUUID(), MEETING_START);

        assertThat(candidates).isEmpty();
        server.verify();
    }

    @Test
    void enabledExchangesTheRefreshTokenAndMapsEventsToContextCandidates() {
        CalendarProperties properties = new CalendarProperties(true, "client-id", "client-secret", "refresh-token", "primary");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"fake-access-token\"}", MediaType.APPLICATION_JSON));

        server.expect(requestTo(startsWith("https://www.googleapis.com/calendar/v3/calendars/primary/events")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer fake-access-token"))
                .andRespond(withSuccess("""
                        {"items":[
                          {"id":"evt-1","summary":"Quarterly review","description":"Confirmed",
                           "start":{"dateTime":"2026-01-15T10:00:00Z"}}
                        ]}
                        """, MediaType.APPLICATION_JSON));

        GoogleCalendarExternalContextAdapter adapter = new GoogleCalendarExternalContextAdapter(builder, properties);

        List<ContextCandidate> candidates = adapter.gather(UUID.randomUUID(), MEETING_START);

        assertThat(candidates).hasSize(1);
        ContextCandidate candidate = candidates.get(0);
        assertThat(candidate.sourceKind()).isEqualTo(SourceKind.CALENDAR_EVENT);
        assertThat(candidate.sourceRef()).isEqualTo("evt-1");
        assertThat(candidate.content()).isEqualTo("Quarterly review: Confirmed");
        assertThat(candidate.occurredAt()).isEqualTo(Instant.parse("2026-01-15T10:00:00Z"));

        server.verify();
    }
}
