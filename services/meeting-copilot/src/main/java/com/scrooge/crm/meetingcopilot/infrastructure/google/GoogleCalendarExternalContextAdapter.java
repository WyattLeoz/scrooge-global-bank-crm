package com.scrooge.crm.meetingcopilot.infrastructure.google;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import com.scrooge.crm.meetingcopilot.infrastructure.config.CalendarProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * Live {@link ExternalContextPort} reading Google Calendar events (Phase 9
 * decided scope). A REST-only connector, not MCP - the spec allows "MCP
 * connectors or connector adapters", and {@code spring-boot-starter-web}
 * already provides {@link RestClient}, so no MCP client dependency is added.
 *
 * <p>Two calls: exchange the refresh token for a short-lived access token,
 * then list events in a window around {@code meetingStart}. When
 * {@link CalendarProperties#enabled()} is false, {@link #gather} makes no
 * network call at all and returns nothing - the intentional "not
 * configured" path, distinct from a real failure while enabled, which is
 * left to throw so {@code ContextAssemblyService}'s existing degradation
 * wrapper (Phase 8) records it - no second error-handling mechanism here.
 */
@Component
public class GoogleCalendarExternalContextAdapter implements ExternalContextPort {

    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String EVENTS_URL_TEMPLATE =
            "https://www.googleapis.com/calendar/v3/calendars/{calendarId}/events?timeMin={timeMin}&timeMax={timeMax}&singleEvents=true&orderBy=startTime";
    private static final Duration WINDOW_BEFORE = Duration.ofDays(7);
    private static final Duration WINDOW_AFTER = Duration.ofDays(7);

    private final RestClient restClient;
    private final CalendarProperties properties;

    public GoogleCalendarExternalContextAdapter(RestClient.Builder restClientBuilder, CalendarProperties properties) {
        this.restClient = Objects.requireNonNull(restClientBuilder, "restClientBuilder").build();
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @Override
    public List<ContextCandidate> gather(UUID clientId, Instant meetingStart) {
        if (!properties.enabled()) {
            return List.of();
        }

        String accessToken = fetchAccessToken();
        CalendarEventsResponse response = restClient.get()
                .uri(EVENTS_URL_TEMPLATE, properties.calendarId(), meetingStart.minus(WINDOW_BEFORE), meetingStart.plus(WINDOW_AFTER))
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(CalendarEventsResponse.class);

        if (response == null || response.items() == null) {
            return List.of();
        }

        return response.items().stream()
                .map(GoogleCalendarExternalContextAdapter::toCandidate)
                .filter(Objects::nonNull)
                .toList();
    }

    private String fetchAccessToken() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        form.add("refresh_token", properties.refreshToken());
        form.add("grant_type", "refresh_token");

        TokenResponse response = restClient.post()
                .uri(TOKEN_URL)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(TokenResponse.class);

        if (response == null || response.accessToken() == null) {
            throw new IllegalStateException("Google token exchange returned no access token");
        }
        return response.accessToken();
    }

    private static ContextCandidate toCandidate(CalendarEvent event) {
        Instant occurredAt = eventInstant(event.start());
        if (occurredAt == null) {
            return null;
        }
        String summary = event.summary() != null ? event.summary() : "(no title)";
        String content = event.description() != null && !event.description().isBlank()
                ? summary + ": " + event.description()
                : summary;
        return new ContextCandidate(SourceKind.CALENDAR_EVENT, event.id(), occurredAt, content);
    }

    private static Instant eventInstant(EventDateTime eventDateTime) {
        if (eventDateTime == null) {
            return null;
        }
        if (eventDateTime.dateTime() != null) {
            return OffsetDateTime.parse(eventDateTime.dateTime()).toInstant();
        }
        if (eventDateTime.date() != null) {
            return LocalDate.parse(eventDateTime.date()).atStartOfDay(ZoneOffset.UTC).toInstant();
        }
        return null;
    }

    private record TokenResponse(@JsonProperty("access_token") String accessToken) {
    }

    private record CalendarEventsResponse(List<CalendarEvent> items) {
    }

    private record CalendarEvent(String id, String summary, String description, EventDateTime start) {
    }

    private record EventDateTime(@JsonProperty("dateTime") String dateTime, String date) {
    }
}
