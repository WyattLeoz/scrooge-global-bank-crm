package com.scrooge.crm.clientrequest.infrastructure.meetings;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import com.scrooge.crm.clientrequest.infrastructure.config.MeetingsProperties;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/** Google Calendar API v3, read with the agent's own access token. Only events that list the client are kept. */
@Component
@ConditionalOnProperty(name = "crm.client-request.meetings.provider", havingValue = "fireflies", matchIfMissing = true)
class GoogleCalendarAdapter implements CalendarPort {

    static final int MAX_EVENTS = 20;

    private final RestClient http;
    private final String base;

    GoogleCalendarAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, MeetingsProperties properties) {
        this.http = http;
        this.base = properties.calendarApiBaseUrl();
    }

    /**
     * A 403 is only a missing permission when Google says so. A disabled Calendar API or a quota refusal also
     * arrives as 403, and asking the agent to reconnect would not help with either. The body is never passed on.
     */
    private static MeetingSourceException forbidden(RestClientResponseException e) {
        String body = e.getResponseBodyAsString().toLowerCase(java.util.Locale.ROOT);
        if (body.contains("insufficient")) {
            return new MeetingSourceException.NotConnected("Reconnect Google Calendar and allow access to your events");
        }
        if (body.contains("service_disabled") || body.contains("accessnotconfigured")) {
            return new MeetingSourceException.Unavailable("The Google Calendar API is not enabled for this deployment", e);
        }
        return new MeetingSourceException.Unavailable("Google Calendar refused the request (403)", e);
    }

    @Override
    public List<CalendarEvent> events(String accessToken, String clientEmail, Instant from, Instant to) {
        URI uri = UriComponentsBuilder.fromUriString(base + "/calendar/v3/calendars/primary/events")
            .queryParam("q", clientEmail)
            .queryParam("timeMin", from)
            .queryParam("timeMax", to)
            .queryParam("singleEvents", true)
            .queryParam("orderBy", "startTime")
            .queryParam("maxResults", MAX_EVENTS)
            .build().encode().toUri();
        EventList list;
        try {
            list = http.get().uri(uri).headers(h -> h.setBearerAuth(accessToken)).retrieve().body(EventList.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 403) {
                throw forbidden(e);
            }
            throw new MeetingSourceException.Unavailable("Google Calendar answered " + e.getStatusCode().value(), e);
        } catch (RestClientException e) {
            throw new MeetingSourceException.Unavailable("Google Calendar could not be reached", e);
        }
        if (list == null || list.items() == null) {
            return List.of();
        }
        return list.items().stream()
            .filter(event -> !"cancelled".equals(event.status()))
            .filter(event -> event.attendees() != null && event.attendees().stream()
                .anyMatch(attendee -> attendee.email() != null && attendee.email().equalsIgnoreCase(clientEmail)))
            .map(GoogleCalendarAdapter::toEvent)
            .filter(event -> event.start() != null)
            .sorted(Comparator.comparing(CalendarEvent::start))
            .toList();
    }

    private static CalendarEvent toEvent(Event event) {
        return new CalendarEvent(event.id(), event.summary() == null || event.summary().isBlank() ? "(No title)" : event.summary(),
            instant(event.start()), instant(event.end()));
    }

    /** A timed event has a dateTime; an all-day one only a date. */
    private static Instant instant(When when) {
        if (when == null) {
            return null;
        }
        if (when.dateTime() != null) {
            return java.time.OffsetDateTime.parse(when.dateTime()).toInstant();
        }
        return when.date() == null ? null : LocalDate.parse(when.date()).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record EventList(List<Event> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Event(String id, String status, String summary, When start, When end, List<Attendee> attendees) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record When(String dateTime, String date) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Attendee(String email) {
    }
}
