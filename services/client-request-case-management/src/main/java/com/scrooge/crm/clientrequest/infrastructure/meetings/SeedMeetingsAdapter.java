package com.scrooge.crm.clientrequest.infrastructure.meetings;

import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A synthetic calendar for local runs and demos ({@code crm.client-request.meetings.provider: seed}): no network and no
 * Google connection. Meetings are read from {@code meetings/seed-meetings.json}, keyed by client email, and dated relative
 * to now so they always look recent.
 */
@Component
@ConditionalOnProperty(name = "crm.client-request.meetings.provider", havingValue = "seed")
class SeedMeetingsAdapter implements CalendarPort {

    private static final String RESOURCE = "meetings/seed-meetings.json";
    private static final ZoneId SINGAPORE = ZoneId.of("Asia/Singapore");

    private final Clock clock;
    private final JsonNode seed;

    SeedMeetingsAdapter(Clock clock) {
        this.clock = clock;
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            this.seed = JsonMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + RESOURCE, e);
        }
    }

    @Override
    public boolean needsGoogleAccess() {
        return false;
    }

    @Override
    public List<CalendarEvent> events(String accessToken, String clientEmail, Instant from, Instant to) {
        List<CalendarEvent> events = new ArrayList<>();
        client(clientEmail).path("past").forEach(p -> {
            Instant start = hourAgo(0).minus(Duration.ofDays(p.path("daysAgo").asInt()));
            events.add(new CalendarEvent(p.path("id").asString(), p.path("title").asString(), start,
                start.plus(Duration.ofMinutes(p.path("durationMinutes").asInt()))));
        });
        client(clientEmail).path("upcoming").forEach(u -> {
            Instant start = hourAgo(0).plus(Duration.ofDays(u.path("startsInDays").asInt()));
            events.add(new CalendarEvent(u.path("id").asString(), u.path("title").asString(), start,
                start.plus(Duration.ofMinutes(u.path("minutes").asInt(30)))));
        });
        return events.stream().filter(e -> !e.start().isBefore(from) && !e.start().isAfter(to))
            .sorted(Comparator.comparing(CalendarEvent::start)).toList();
    }

    /**
     * The seed clients' meetings, as {@link #events} gives them. Clients not in the seed file (such as the dev demo clients)
     * get made-up meetings instead, so the brief and the debrief prompt have something to show: the first three by email
     * have a review tomorrow at 10:00 Singapore time, a call that ended an hour ago, and a renewal in three days. The review
     * and the call have made-up Google Meet links, so the notetaker can be tried against a local notetaker.
     */
    @Override
    public List<AgendaEvent> agenda(String accessToken, Set<String> clientEmails, Instant from, Instant to) {
        List<AgendaEvent> agenda = new ArrayList<>();
        List<String> unseeded = new ArrayList<>();
        for (String email : clientEmails.stream().sorted().toList()) {
            if (client(email).isMissingNode()) {
                unseeded.add(email);
                continue;
            }
            events(accessToken, email, from, to).forEach(e -> agenda.add(new AgendaEvent(e.id(), e.title(), e.start(), e.end(), Set.of(email))));
        }
        Instant tenTomorrow = clock.instant().atZone(SINGAPORE).toLocalDate().plusDays(1).atTime(10, 0).atZone(SINGAPORE).toInstant();
        List<AgendaEvent> madeUp = List.of(
            new AgendaEvent("seed-agenda-review", "Portfolio review", tenTomorrow, tenTomorrow.plus(Duration.ofMinutes(45)), Set.of(),
                "https://meet.google.com/abc-defg-hij"),
            new AgendaEvent("seed-agenda-call", "Catch-up call", hourAgo(2), hourAgo(1), Set.of(), "https://meet.google.com/klm-nopq-rst"),
            new AgendaEvent("seed-agenda-renewal", "Fixed deposit renewal", tenTomorrow.plus(Duration.ofDays(2)).plus(Duration.ofHours(5)),
                tenTomorrow.plus(Duration.ofDays(2)).plus(Duration.ofHours(5)).plus(Duration.ofMinutes(30)), Set.of()));
        for (int i = 0; i < Math.min(unseeded.size(), madeUp.size()); i++) {
            AgendaEvent e = madeUp.get(i);
            agenda.add(new AgendaEvent(e.id() + "-" + i, e.title(), e.start(), e.end(), Set.of(unseeded.get(i)), e.meetUrl()));
        }
        return agenda.stream().filter(e -> !e.start().isBefore(from) && !e.start().isAfter(to))
            .sorted(Comparator.comparing(AgendaEvent::start)).toList();
    }

    /** Whole hours, so the same meeting keeps its time for as long as the hour lasts. */
    private Instant hourAgo(int hours) {
        return clock.instant().truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(hours));
    }

    private JsonNode client(String email) {
        return seed.path("clients").path(email == null ? "" : email.toLowerCase(Locale.ROOT));
    }
}