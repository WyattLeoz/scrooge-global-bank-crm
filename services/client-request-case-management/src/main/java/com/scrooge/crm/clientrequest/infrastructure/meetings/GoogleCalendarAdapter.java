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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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
    /** A week and a half of a busy agent's calendar. */
    static final int MAX_AGENDA_EVENTS = 100;
    private static final Pattern MEET_LINK = Pattern.compile("https://meet\\.google\\.com/[a-z]{3}-[a-z]{4}-[a-z]{3}");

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
        return list(accessToken, UriComponentsBuilder.fromUriString(base + "/calendar/v3/calendars/primary/events")
            .queryParam("q", clientEmail), from, to, MAX_EVENTS).stream()
            .filter(event -> event.attendees() != null && event.attendees().stream()
                .anyMatch(attendee -> attendee.email() != null && attendee.email().equalsIgnoreCase(clientEmail)))
            .map(GoogleCalendarAdapter::toEvent)
            .filter(event -> event.start() != null)
            .sorted(Comparator.comparing(CalendarEvent::start))
            .toList();
    }

    /** One read of the whole window: searching once per client would cost a call each. */
    @Override
    public List<AgendaEvent> agenda(String accessToken, Set<String> clientEmails, Instant from, Instant to) {
        List<AgendaEvent> found = new ArrayList<>();
        for (Event event : list(accessToken, UriComponentsBuilder.fromUriString(base + "/calendar/v3/calendars/primary/events"),
                from, to, MAX_AGENDA_EVENTS)) {
            Set<String> clients = event.attendees() == null ? Set.of() : event.attendees().stream()
                .map(Attendee::email)
                .filter(Objects::nonNull)
                .map(email -> email.strip().toLowerCase(Locale.ROOT))
                .filter(clientEmails::contains)
                .collect(Collectors.toSet());
            CalendarEvent timed = toEvent(event);
            if (!clients.isEmpty() && timed.start() != null) {
                found.add(new AgendaEvent(timed.id(), timed.title(), timed.start(), timed.end(), clients, meetUrl(event)));
            }
        }
        found.sort(Comparator.comparing(AgendaEvent::start));
        return found;
    }

    /**
     * The event's Google Meet link: {@code hangoutLink}, or the video entry point of its conference data. Anything that is
     * not a {@code https://meet.google.com/} address is left out, so the notetaker is never sent anywhere else.
     */
    private static String meetUrl(Event event) {
        if (isMeet(event.hangoutLink())) {
            return event.hangoutLink();
        }
        if (event.conferenceData() == null || event.conferenceData().entryPoints() == null) {
            return null;
        }
        return event.conferenceData().entryPoints().stream()
            .filter(e -> "video".equals(e.entryPointType()) && isMeet(e.uri()))
            .map(EntryPoint::uri).findFirst().orElse(null);
    }

    private static boolean isMeet(String url) {
        return url != null && MEET_LINK.matcher(url).matches();
    }

    /** Timed and all-day events in the window, cancelled ones left out. */
    private List<Event> list(String accessToken, UriComponentsBuilder query, Instant from, Instant to, int max) {
        URI uri = query
            .queryParam("timeMin", from)
            .queryParam("timeMax", to)
            .queryParam("singleEvents", true)
            .queryParam("orderBy", "startTime")
            .queryParam("maxResults", max)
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
        return list.items().stream().filter(event -> !"cancelled".equals(event.status())).toList();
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
    private record Event(String id, String status, String summary, When start, When end, List<Attendee> attendees, String hangoutLink,
                 ConferenceData conferenceData) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ConferenceData(List<EntryPoint> entryPoints) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record EntryPoint(String entryPointType, String uri) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record When(String dateTime, String date) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Attendee(String email) {
    }
}
