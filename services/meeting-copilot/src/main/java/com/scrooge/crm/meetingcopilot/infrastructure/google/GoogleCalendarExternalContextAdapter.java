package com.scrooge.crm.meetingcopilot.infrastructure.google;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.context.ContextBudget;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import com.scrooge.crm.meetingcopilot.infrastructure.connector.ConnectorRestClientConfig;
import com.scrooge.crm.meetingcopilot.infrastructure.connector.ProviderCalls;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Live {@link ExternalContextPort} reading Google Calendar events with the <em>calling Agent's own</em>
 * Calendar connection ({@link ConnectorConnectionService}) - their primary calendar, never a shared one.
 * A REST-only connector, not MCP - the spec allows "MCP connectors or connector adapters", and
 * {@code spring-boot-starter-web} already provides {@link RestClient}, so no MCP client dependency is added.
 *
 * <p>One call: list events from {@code lookback} before the anchor to {@code lookahead} after it - the same
 * {@link ContextBudget} window the selection policy applies, so the adapter never fetches what would be thrown
 * away and never stops short of what would be kept. Google's {@code timeMin} bounds an event's <em>end</em> and
 * {@code timeMax} its <em>start</em>, so an event under way at {@code timeMin} is included. An unusable connection
 * or a provider error surfaces as a {@code SourceUnavailableException}, so {@code ContextAssemblyService} reports
 * the calendar as unavailable instead of as having no events.
 *
 * <p>Each event's content says <em>when</em> it is (date, start-end and time zone) and who is in it: without the
 * date the model cannot tell a meeting next week from one last month.
 *
 * <p><b>Client-filtered (invariant 3).</b> An Agent's calendar holds every client's events, so the query is
 * narrowed with the client's registered address and every event is then required to have that address as an
 * attendee or the organiser. The {@code q} search also matches titles and descriptions, so on its own it
 * would let another person's event through; the attendee check is the guarantee. A client with no usable
 * address gets nothing.
 *
 * <p>ponytail: one page (Google's default 250 events, oldest first). A calendar with more matches than that in the
 * window would lose the newest; follow {@code nextPageToken} if that ever happens.
 */
@Component
public class GoogleCalendarExternalContextAdapter implements ExternalContextPort {

    private static final Logger log = LoggerFactory.getLogger(GoogleCalendarExternalContextAdapter.class);

    // singleEvents=true expands recurring events into their occurrences, which orderBy=startTime requires.
    private static final String EVENTS_URL_TEMPLATE =
            "https://www.googleapis.com/calendar/v3/calendars/primary/events"
                    + "?timeMin={timeMin}&timeMax={timeMax}&singleEvents=true&orderBy=startTime&q={q}";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter ZONE_NAME = DateTimeFormatter.ofPattern("zzz", Locale.ENGLISH);
    /** Singapore English carries "SGT"; plain English carries the US, UK, Indian, Japanese and Australian ones. */
    private static final List<Locale> ABBREVIATION_LOCALES = List.of(Locale.ENGLISH, Locale.forLanguageTag("en-SG"));
    /** A long attendee list is noise for the model; the rest are counted. */
    private static final int MAX_NAMED_ATTENDEES = 10;

    private final RestClient restClient;
    private final ConnectorConnectionService connections;
    private final ContextBudget budget;

    public GoogleCalendarExternalContextAdapter(
            @Qualifier(ConnectorRestClientConfig.PROVIDER) RestClient restClient, ConnectorConnectionService connections,
            ContextBudget budget) {
        this.restClient = Objects.requireNonNull(restClient, "restClient");
        this.connections = Objects.requireNonNull(connections, "connections");
        this.budget = Objects.requireNonNull(budget, "budget");
    }

    @Override
    public boolean isAvailable(UUID agentId) {
        return connections.hasConnection(agentId, ConnectorProvider.GOOGLE_CALENDAR);
    }

    @Override
    public List<ContextCandidate> gather(UUID agentId, UUID clientId, String clientEmail, Instant anchor) {
        if (clientEmail == null || clientEmail.isBlank()) {
            return List.of();
        }

        Instant timeMin = anchor.minus(budget.lookback());
        Instant timeMax = anchor.plus(budget.lookahead());
        String accessToken = connections.accessToken(agentId, ConnectorProvider.GOOGLE_CALENDAR);
        // The Agent's own Google account, so each event's link opens there and not in the browser's first account.
        String account = connections.accountLabel(agentId, ConnectorProvider.GOOGLE_CALENDAR).orElse(null);
        CalendarEventsResponse response = ProviderCalls.call(() -> restClient.get()
                .uri(EVENTS_URL_TEMPLATE, timeMin, timeMax, clientEmail)
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(CalendarEventsResponse.class));

        if (response == null || response.items() == null) {
            log.info("calendar window {} to {}: 0 events returned", timeMin, timeMax);
            return List.of();
        }

        List<CalendarEvent> involved = response.items().stream().filter(event -> involves(event, clientEmail)).toList();
        // Counts only: enough to tell "Google returned nothing" from "returned events, none with this client".
        log.info("calendar window {} to {}: {} events returned, {} involve the client",
                timeMin, timeMax, response.items().size(), involved.size());

        return involved.stream()
                .map(event -> toCandidate(event, account, response.timeZone()))
                .filter(Objects::nonNull)
                .toList();
    }

    @Override
    public String toolName() {
        return "search_calendar";
    }

    /** True only when the client's address is an attendee or the organiser of the event. */
    private static boolean involves(CalendarEvent event, String clientEmail) {
        boolean attendee = event.attendees() != null && event.attendees().stream()
                .anyMatch(person -> person.email() != null && person.email().equalsIgnoreCase(clientEmail));
        boolean organizer = event.organizer() != null && event.organizer().email() != null
                && event.organizer().email().equalsIgnoreCase(clientEmail);
        return attendee || organizer;
    }

    private static ContextCandidate toCandidate(CalendarEvent event, String account, String calendarZone) {
        Instant occurredAt = eventInstant(event.start());
        if (occurredAt == null) {
            return null;
        }
        String summary = event.summary() != null ? event.summary() : "(no title)";
        // htmlLink is Google Calendar's own permalink for the event - a real deep link, never fabricated (Kz's
        // explicit instruction). Only the account is added: a bare link opens in the browser's first signed-in
        // account, which is often not the one that owns the event.
        String link = GoogleAccountLinks.withAccount(event.htmlLink(), account);
        return new ContextCandidate(SourceKind.CALENDAR_EVENT, event.id(), occurredAt, content(event, summary, calendarZone), summary, link);
    }

    /** "Portfolio review - Mon 12 Oct 2026, 10:00-11:00 SGT. Organizer: Amelia Tan. Attendees: ... Description." */
    private static String content(CalendarEvent event, String summary, String calendarZone) {
        List<String> sentences = new ArrayList<>();
        sentences.add(summary + " - " + when(event, calendarZone) + ".");
        if (event.organizer() != null && name(event.organizer()) != null) {
            sentences.add("Organizer: " + name(event.organizer()) + ".");
        }
        List<String> attendees = event.attendees() == null ? List.of() : event.attendees().stream()
                .map(GoogleCalendarExternalContextAdapter::name).filter(Objects::nonNull).toList();
        if (!attendees.isEmpty()) {
            String named = String.join(", ", attendees.stream().limit(MAX_NAMED_ATTENDEES).toList());
            int more = attendees.size() - MAX_NAMED_ATTENDEES;
            sentences.add("Attendees: " + named + (more > 0 ? " and " + more + " more" : "") + ".");
        }
        if (event.description() != null && !event.description().isBlank()) {
            sentences.add(event.description().strip());
        }
        return String.join(" ", sentences);
    }

    /** The display name Google gave, else the address; null when the person has neither. */
    private static String name(EventPerson person) {
        return Stream.of(person.displayName(), person.email())
                .filter(value -> value != null && !value.isBlank())
                .findFirst().orElse(null);
    }

    /**
     * The date, times and zone, in the event's own zone: the event's {@code timeZone}, else the calendar's, else the
     * fixed offset the timestamp carries. All-day events have a date and no times, and Google's end date is exclusive.
     */
    private static String when(CalendarEvent event, String calendarZone) {
        EventDateTime start = event.start();
        EventDateTime end = event.end();
        if (start.dateTime() == null) {
            LocalDate first = LocalDate.parse(start.date());
            LocalDate last = end != null && end.date() != null ? LocalDate.parse(end.date()).minusDays(1) : first;
            return last.isAfter(first) ? DAY.format(first) + " to " + DAY.format(last) + " (all day)" : DAY.format(first) + " (all day)";
        }
        OffsetDateTime startAt = OffsetDateTime.parse(start.dateTime());
        ZoneId zone = zoneOf(start.timeZone(), calendarZone, startAt.getOffset());
        ZonedDateTime from = startAt.toInstant().atZone(zone);
        String zoneLabel = zoneLabel(from);
        if (end == null || end.dateTime() == null) {
            return DAY.format(from) + ", " + CLOCK.format(from) + " " + zoneLabel;
        }
        ZonedDateTime to = OffsetDateTime.parse(end.dateTime()).toInstant().atZone(zone);
        if (from.toLocalDate().equals(to.toLocalDate())) {
            return DAY.format(from) + ", " + CLOCK.format(from) + "-" + CLOCK.format(to) + " " + zoneLabel;
        }
        return DAY.format(from) + ", " + CLOCK.format(from) + " to " + DAY.format(to) + ", " + CLOCK.format(to) + " " + zoneLabel;
    }

    private static ZoneId zoneOf(String eventZone, String calendarZone, ZoneOffset offset) {
        for (String id : new String[] {eventZone, calendarZone}) {
            if (id != null && !id.isBlank()) {
                try {
                    return ZoneId.of(id);
                } catch (DateTimeException unknownZone) {
                    // Not a zone this JVM knows: fall through to the next, and finally to the timestamp's own offset.
                }
            }
        }
        return offset;
    }

    /**
     * "SGT" or "EDT" for a named zone, "UTC+08:00" when only an offset is known or the zone has no abbreviation. The
     * JDK's locale data holds an abbreviation per locale, not per zone (plain English has "EDT" but no "SGT"), so each
     * of {@link #ABBREVIATION_LOCALES} is tried and the first real abbreviation wins; "GMT+08:00" is not one.
     */
    private static String zoneLabel(ZonedDateTime at) {
        if (!(at.getZone() instanceof ZoneOffset)) {
            for (Locale locale : ABBREVIATION_LOCALES) {
                String name = ZONE_NAME.withLocale(locale).format(at);
                if (!name.matches("GMT[+-].*")) {
                    return name;
                }
            }
        }
        ZoneOffset offset = at.getOffset();
        return offset.getTotalSeconds() == 0 ? "UTC" : "UTC" + offset.getId();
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

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CalendarEventsResponse(String timeZone, List<CalendarEvent> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CalendarEvent(
            String id, String summary, String description, String htmlLink, EventDateTime start, EventDateTime end,
            List<EventPerson> attendees, EventPerson organizer) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record EventPerson(String email, String displayName) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record EventDateTime(@JsonProperty("dateTime") String dateTime, String date, String timeZone) {
    }
}
