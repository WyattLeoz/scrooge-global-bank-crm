package com.scrooge.crm.clientrequest.infrastructure.meetings;

import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import com.scrooge.crm.clientrequest.infrastructure.config.MeetingsProperties;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fireflies GraphQL API, called with the agent's own key. GraphQL failures arrive as an {@code errors} array,
 * with or without an HTTP error status; both are mapped to a fixed message. Nothing here logs the key,
 * a query, a transcript or an answer.
 */
@Component
@ConditionalOnProperty(name = "crm.client-request.meetings.provider", havingValue = "fireflies", matchIfMissing = true)
class FirefliesTranscriptAdapter implements TranscriptPort {

    static final String ACCOUNT = "query { user { email name } }";
    static final String LIST = "query($email: String!, $from: DateTime, $to: DateTime) { transcripts(participants: [$email], "
        + "fromDate: $from, toDate: $to, limit: 10) { id title date duration transcript_url cal_id calendar_id participants organizer_email } }";
    static final String ONE = "query($id: String!) { transcript(id: $id) { id title date duration transcript_url cal_id "
        + "calendar_id organizer_email participants speakers { id name } sentences { index speaker_name speaker_id text start_time } } }";

    /** Fireflies documents YYYY-MM-DDTHH:mm:ss.sssZ; Instant.toString() drops the fraction when it is zero. */
    private static final DateTimeFormatter FIREFLIES_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final RestClient http;
    private final String endpoint;
    private final JsonMapper json = JsonMapper.builder().build();

    FirefliesTranscriptAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, MeetingsProperties properties) {
        this.http = http;
        this.endpoint = properties.firefliesApiBaseUrl() + "/graphql";
    }

    @Override
    public Account account(String key) {
        JsonNode user = query(key, ACCOUNT, Map.of()).path("user");
        if (!user.isObject()) {
            throw new MeetingSourceException.Rejected("Fireflies did not accept that API key", null);
        }
        return new Account(text(user, "email"), text(user, "name"));
    }

    @Override
    public List<TranscriptSummary> transcripts(String key, String clientEmail, Instant from, Instant to) {
        JsonNode found = query(key, LIST, Map.of("email", clientEmail, "from", FIREFLIES_DATE.format(from), "to", FIREFLIES_DATE.format(to))).path("transcripts");
        List<TranscriptSummary> summaries = new ArrayList<>();
        if (found.isArray()) {
            found.forEach(node -> summary(node).ifPresent(summaries::add));
        }
        summaries.sort((a, b) -> b.startedAt().compareTo(a.startedAt()));
        return summaries;
    }

    @Override
    public Transcript transcript(String key, String transcriptId) {
        JsonNode node = query(key, ONE, Map.of("id", transcriptId)).path("transcript");
        TranscriptSummary summary = summary(node)
            .orElseThrow(() -> new MeetingSourceException.Unavailable("Fireflies returned no such meeting", null));
        List<String> participants = new ArrayList<>();
        node.path("participants").forEach(p -> participants.add(p.asString("")));
        List<Sentence> sentences = new ArrayList<>();
        node.path("sentences").forEach(s -> {
            String speaker = text(s, "speaker_name");
            String line = text(s, "text");
            if (speaker != null && line != null) {
                sentences.add(new Sentence(speaker, line, (int) Math.max(0, Math.floor(s.path("start_time").asDouble(0)))));
            }
        });
        return new Transcript(summary, text(node, "organizer_email"), participants, sentences);
    }

    private Optional<TranscriptSummary> summary(JsonNode node) {
        String id = text(node, "id");
        Instant started = started(node.path("date"));
        if (id == null || started == null) {
            return Optional.empty();
        }
        String calendarId = text(node, "cal_id") != null ? text(node, "cal_id") : text(node, "calendar_id");
        // Fireflies reports the length in minutes.
        Integer seconds = node.path("duration").isNumber() ? (int) Math.round(node.path("duration").asDouble() * 60) : null;
        String title = text(node, "title");
        return Optional.of(new TranscriptSummary(id, title == null ? "(Untitled meeting)" : title, started, seconds,
            text(node, "transcript_url"), calendarId));
    }

    /** Epoch milliseconds, or an ISO timestamp. */
    private static Instant started(JsonNode date) {
        try {
            if (date.isNumber()) {
                return Instant.ofEpochMilli(date.asLong());
            }
            return date.isString() ? Instant.parse(date.asString()) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private JsonNode query(String key, String query, Map<String, Object> variables) {
        String body;
        try {
            body = http.post().uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                .body(Map.of("query", query, "variables", variables))
                .retrieve().body(String.class);
        } catch (RestClientResponseException e) {
            throw failure(e.getStatusCode().value(), parse(e.getResponseBodyAsString()).path("errors"), e);
        } catch (RestClientException e) {
            throw new MeetingSourceException.Unavailable("Fireflies could not be reached", e);
        }
        JsonNode root = parse(body);
        JsonNode errors = root.path("errors");
        if (errors.isArray() && !errors.isEmpty()) {
            throw failure(200, errors, null);
        }
        JsonNode data = root.path("data");
        if (!data.isObject()) {
            throw new MeetingSourceException.Unavailable("Fireflies returned no data", null);
        }
        return data;
    }

    /** Never carries the error text onward: it can echo the query or the key. */
    private static MeetingSourceException failure(int status, JsonNode errors, Throwable cause) {
        String first = errors.isArray() && !errors.isEmpty() ? errors.get(0).toString().toLowerCase(Locale.ROOT) : "";
        if (status == 429 || first.contains("too_many_requests") || first.contains("rate limit") || first.contains("too many")) {
            return new MeetingSourceException.Unavailable("Fireflies is limiting requests. Try again in a minute.", cause);
        }
        if (status == 401 || status == 403 || first.contains("auth") || first.contains("api key") || first.contains("forbidden")) {
            return new MeetingSourceException.Rejected("Fireflies did not accept that API key", cause);
        }
        return new MeetingSourceException.Unavailable("Fireflies could not answer (" + status + ")", cause);
    }

    private JsonNode parse(String body) {
        try {
            return body == null || body.isBlank() ? json.createObjectNode() : json.readTree(body);
        } catch (RuntimeException e) {
            return json.createObjectNode();
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}