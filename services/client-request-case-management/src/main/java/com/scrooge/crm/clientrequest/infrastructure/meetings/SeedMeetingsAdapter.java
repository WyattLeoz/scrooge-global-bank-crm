package com.scrooge.crm.clientrequest.infrastructure.meetings;

import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Synthetic meetings for local runs and demos ({@code crm.client-request.meetings.provider: seed}): no network, no keys,
 * no Google connection. Meetings are read from {@code meetings/seed-meetings.json}, keyed by client email, and dated
 * relative to now so they always look recent. They have no recording page, so no source URL. Every other provider detail
 * stays the same, including the model that reads them.
 */
@Component
@ConditionalOnProperty(name = "crm.client-request.meetings.provider", havingValue = "seed")
class SeedMeetingsAdapter implements TranscriptPort, CalendarPort {

    private static final String RESOURCE = "meetings/seed-meetings.json";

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
    public boolean needsKey() {
        return false;
    }

    @Override
    public boolean needsGoogleAccess() {
        return false;
    }

    @Override
    public Account account(String key) {
        return new Account(seed.path("agent").path("email").asString(), seed.path("agent").path("name").asString());
    }

    @Override
    public List<TranscriptSummary> transcripts(String key, String clientEmail, Instant from, Instant to) {
        List<TranscriptSummary> found = new ArrayList<>();
        client(clientEmail).path("transcripts").forEach(t -> {
            TranscriptSummary summary = summary(t);
            if (!summary.startedAt().isBefore(from) && !summary.startedAt().isAfter(to)) {
                found.add(summary);
            }
        });
        found.sort(Comparator.comparing(TranscriptSummary::startedAt).reversed());
        return found;
    }

    @Override
    public Transcript transcript(String key, String transcriptId) {
        for (String email : emails()) {
            for (JsonNode t : client(email).path("transcripts")) {
                if (transcriptId.equals(t.path("id").asString())) {
                    List<Sentence> sentences = new ArrayList<>();
                    t.path("sentences").forEach(s -> sentences.add(new Sentence(s.path("speaker").asString(),
                        s.path("text").asString(), s.path("start").asInt())));
                    return new Transcript(summary(t), t.path("organizerEmail").asString(),
                        List.of(email, seed.path("agent").path("email").asString()), sentences);
                }
            }
        }
        throw new MeetingSourceException.Unavailable("No such seed meeting", null);
    }

    @Override
    public List<CalendarEvent> events(String accessToken, String clientEmail, Instant from, Instant to) {
        List<CalendarEvent> events = new ArrayList<>();
        client(clientEmail).path("transcripts").forEach(t -> {
            TranscriptSummary summary = summary(t);
            events.add(new CalendarEvent(summary.calendarEventId(), summary.title(), summary.startedAt(),
                summary.startedAt().plusSeconds(summary.durationSeconds())));
        });
        client(clientEmail).path("upcoming").forEach(u -> {
            Instant start = hourAgo(0).plus(Duration.ofDays(u.path("startsInDays").asInt()));
            events.add(new CalendarEvent(u.path("id").asString(), u.path("title").asString(), start,
                start.plus(Duration.ofMinutes(u.path("minutes").asInt(30)))));
        });
        return events.stream().filter(e -> !e.start().isBefore(from) && !e.start().isAfter(to))
            .sorted(Comparator.comparing(CalendarEvent::start)).toList();
    }

    private TranscriptSummary summary(JsonNode t) {
        Instant started = hourAgo(0).minus(Duration.ofDays(t.path("daysAgo").asInt()));
        String id = t.path("id").asString();
        return new TranscriptSummary(id, t.path("title").asString(), started, t.path("durationMinutes").asInt() * 60,
            null, t.path("calendarEventId").asString());
    }

    /** Whole hours, so the same meeting keeps its time for as long as the hour lasts. */
    private Instant hourAgo(int hours) {
        return clock.instant().truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(hours));
    }

    private JsonNode client(String email) {
        return seed.path("clients").path(email == null ? "" : email.toLowerCase(Locale.ROOT));
    }

    private List<String> emails() {
        List<String> emails = new ArrayList<>();
        seed.path("clients").propertyNames().forEach(emails::add);
        return emails;
    }
}