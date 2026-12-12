package com.scrooge.crm.meetingcopilot.infrastructure.zoom;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.context.ContextBudget;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import com.scrooge.crm.meetingcopilot.infrastructure.config.OAuthProperties;
import com.scrooge.crm.meetingcopilot.infrastructure.connector.ConnectorRestClientConfig;
import com.scrooge.crm.meetingcopilot.infrastructure.connector.ProviderCalls;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.HtmlUtils;

/**
 * Live {@link ExternalContextPort} reading the transcripts of recorded Zoom meetings the client attended, with the
 * <em>calling Agent's own</em> Zoom connection ({@link ConnectorConnectionService}): the recordings are the Agent's
 * (Zoom's {@code /users/me}), never an account-wide listing. What was said in the meeting is what Gmail and
 * Calendar cannot give; each transcript becomes one {@code ZOOM_MEETING_NOTE} item in the meeting's snapshot.
 *
 * <p>The window is {@code lookback} before the anchor to {@code lookahead} after it, capped at now (nothing has been
 * recorded in the future). Zoom's recordings list allows one month per request, so the window is read in 30-day
 * slices, each followed through {@code next_page_token} up to a hard bound, and every meeting's
 * {@code start_time} is checked against the exact window again here.
 *
 * <p><b>Client-filtered (invariant 3).</b> An Agent's recordings hold every client's meetings and the internal ones.
 * A meeting is kept only when {@code /past_meetings/{uuid}/participants} lists the client's registered address as a
 * participant's {@code user_email}. The topic and the transcript are never matched against: a stand-up that merely
 * <em>mentions</em> the client is not a meeting the client attended. A meeting whose participants cannot be read is
 * skipped; it is never included on a guess. A client with no usable address gets nothing.
 *
 * <p><b>The token goes only to Zoom.</b> A recording's {@code download_url} is fetched with the Bearer token only when
 * its host is the configured API host or {@code zoom.us} / {@code *.zoom.us}. Zoom answers with a redirect to a
 * presigned URL; the shared client does not follow redirects, so it is followed once here and <em>without</em> the
 * token.
 *
 * <p>Failures are reported, not hidden: an unusable connection or a provider error surfaces as a
 * {@code SourceUnavailableException}, so the caller says "Zoom is unavailable" rather than "no meetings".
 *
 * <p>ponytail: at most {@link #MAX_PARTICIPANT_CHECKS} meetings are checked for the client, newest first, so a turn
 * stays a bounded number of calls. An Agent with more recorded meetings than that between now and the client's
 * latest one would not see it. Zoom has no search by participant; page on if that ever happens. A meeting with more
 * than 300 participants is read as one page, so a client past the first page is skipped (the safe direction).
 */
@Component
public class ZoomRecordingExternalContextAdapter implements ExternalContextPort {

    private static final Logger log = LoggerFactory.getLogger(ZoomRecordingExternalContextAdapter.class);

    /** Newest first; a transcript is long, so a few are plenty to prepare from. */
    private static final int MAX_MEETINGS = 3;
    /** Most of a transcript that is kept as the item's content. The transcript is for context, not an archive. */
    private static final int MAX_TRANSCRIPT_CHARACTERS = 6000;
    /** {@code context_item.title} is VARCHAR(255); an overlong topic would fail the insert, losing the whole turn. */
    private static final int MAX_TOPIC_CHARACTERS = 254;
    /** {@code context_item.source_url} is VARCHAR(500); a longer link is dropped rather than cut (a cut link is wrong). */
    private static final int MAX_URL_CHARACTERS = 500;
    /** Zoom allows one month per recordings request; 30 days is always inside it. */
    private static final int SLICE_DAYS = 30;
    private static final int PAGE_SIZE = 30;
    private static final int MAX_PAGES_PER_SLICE = 5;
    private static final int MAX_PARTICIPANT_CHECKS = 25;

    private static final String TRANSCRIPT_FILE = "TRANSCRIPT";
    private static final String COMPLETED = "completed";

    /** The bank's local zone, so a meeting reads the way the Agent sees it. The label is fixed because the zone is. */
    private static final ZoneId BANK_ZONE = ZoneId.of("Asia/Singapore");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

    /** An address with no whitespace, quotes, brackets or list separators: the same guard the Gmail adapter uses. */
    private static final Pattern SAFE_ADDRESS = Pattern.compile("^[^\\s()\"'<>,;]+@[^\\s()\"'<>,;]+$");
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\u00A0]+");
    /** WebVTT's voice span, {@code <v Maya Lim>text</v>}: the speaker is in the tag, not the text. */
    private static final Pattern VOICE_TAG = Pattern.compile("^<v(?:\\.[^\\s>]*)?\\s+([^>]+)>");
    private static final Pattern MARKUP = Pattern.compile("<[^>]*>");

    private final RestClient restClient;
    private final ConnectorConnectionService connections;
    private final ContextBudget budget;
    private final Clock clock;
    private final String apiBaseUrl;

    public ZoomRecordingExternalContextAdapter(
            @Qualifier(ConnectorRestClientConfig.PROVIDER) RestClient restClient, ConnectorConnectionService connections,
            ContextBudget budget, OAuthProperties properties, Clock clock) {
        this.restClient = Objects.requireNonNull(restClient, "restClient");
        this.connections = Objects.requireNonNull(connections, "connections");
        this.budget = Objects.requireNonNull(budget, "budget");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.apiBaseUrl = Objects.requireNonNull(properties, "properties").zoom().apiBaseUrl();
    }

    @Override
    public boolean isAvailable(UUID agentId) {
        return connections.hasConnection(agentId, ConnectorProvider.ZOOM);
    }

    @Override
    public String toolName() {
        return "search_zoom";
    }

    @Override
    public List<ContextCandidate> gather(UUID agentId, UUID clientId, String clientEmail, Instant anchor) {
        if (clientEmail == null || !SAFE_ADDRESS.matcher(clientEmail).matches()) {
            return List.of();
        }
        if (apiBaseUrl == null || apiBaseUrl.isBlank()) {
            throw new SourceUnavailableException(Reason.NOT_CONNECTED, "zoom is not configured in this environment");
        }

        String accessToken = connections.accessToken(agentId, ConnectorProvider.ZOOM);
        Instant from = anchor.minus(budget.lookback());
        Instant to = earlier(anchor.plus(budget.lookahead()), clock.instant());
        if (to.isBefore(from)) {
            return List.of();
        }

        List<Recorded> recorded = recordedMeetings(accessToken, from, to);
        List<ContextCandidate> found = new ArrayList<>();
        int checked = 0;
        int unreadable = 0;
        for (Recorded meeting : recorded) {
            if (found.size() >= MAX_MEETINGS || checked >= MAX_PARTICIPANT_CHECKS) {
                break;
            }
            checked++;
            Boolean attended = attended(accessToken, meeting.uuid(), clientEmail);
            if (attended == null) {
                unreadable++;
            } else if (attended) {
                ContextCandidate candidate = candidate(meeting, downloadTranscript(accessToken, meeting.transcriptUrl()));
                if (candidate != null) {
                    found.add(candidate);
                }
            }
        }
        if (checked > 0 && unreadable == checked) {
            // Every lookup failed: that is Zoom failing, not "the client attended nothing".
            throw new SourceUnavailableException(Reason.PROVIDER_ERROR, "no meeting's participants could be read");
        }
        // Counts only: enough to tell "Zoom returned nothing" from "returned meetings, none with this client".
        log.info("zoom window {} to {}: {} recorded meetings with a transcript, {} checked, {} kept",
                from, to, recorded.size(), checked, found.size());
        return List.copyOf(found);
    }

    // --- the Agent's recordings -----------------------------------------------------------------

    /** One meeting that has a finished transcript, with the start time already parsed. */
    private record Recorded(String uuid, String topic, Instant start, Integer duration, String shareUrl, String transcriptUrl) {
    }

    /** Every meeting in {@code [from, to]} with a completed transcript file, newest first. */
    private List<Recorded> recordedMeetings(String accessToken, Instant from, Instant to) {
        Map<String, Recorded> byUuid = new LinkedHashMap<>();
        LocalDate last = to.atZone(ZoneOffset.UTC).toLocalDate();
        for (LocalDate start = from.atZone(ZoneOffset.UTC).toLocalDate(); !start.isAfter(last); start = start.plusDays(SLICE_DAYS)) {
            LocalDate end = start.plusDays(SLICE_DAYS - 1);
            LocalDate sliceEnd = end.isAfter(last) ? last : end;
            String pageToken = null;
            for (int page = 0; page < MAX_PAGES_PER_SLICE; page++) {
                RecordingsResponse response = listRecordings(accessToken, start, sliceEnd, pageToken);
                if (response != null && response.meetings() != null) {
                    for (ZoomMeeting meeting : response.meetings()) {
                        Recorded recorded = withTranscript(meeting, from, to);
                        if (recorded != null) {
                            byUuid.putIfAbsent(recorded.uuid(), recorded);
                        }
                    }
                }
                pageToken = response == null ? null : response.nextPageToken();
                if (pageToken == null || pageToken.isBlank()) {
                    break;
                }
            }
        }
        return byUuid.values().stream().sorted(Comparator.comparing(Recorded::start).reversed()).toList();
    }

    private RecordingsResponse listRecordings(String accessToken, LocalDate from, LocalDate to, String pageToken) {
        URI uri = URI.create(apiBaseUrl + "/users/me/recordings?from=" + from + "&to=" + to + "&page_size=" + PAGE_SIZE
                + (pageToken == null ? "" : "&next_page_token=" + encode(pageToken)));
        return ProviderCalls.call(() -> restClient.get().uri(uri)
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(RecordingsResponse.class));
    }

    /** The meeting if it started inside the exact window and has a completed transcript; null otherwise. */
    private static Recorded withTranscript(ZoomMeeting meeting, Instant from, Instant to) {
        if (meeting == null || meeting.uuid() == null || meeting.uuid().isBlank() || meeting.startTime() == null
                || meeting.recordingFiles() == null) {
            return null;
        }
        Instant start;
        try {
            start = Instant.parse(meeting.startTime());
        } catch (DateTimeParseException unreadable) {
            return null;
        }
        if (start.isBefore(from) || start.isAfter(to)) {
            return null;
        }
        return meeting.recordingFiles().stream()
                .filter(file -> TRANSCRIPT_FILE.equals(file.fileType()) && COMPLETED.equals(file.status())
                        && file.downloadUrl() != null && !file.downloadUrl().isBlank())
                .findFirst()
                .map(file -> new Recorded(meeting.uuid(), meeting.topic(), start, meeting.duration(), meeting.shareUrl(), file.downloadUrl()))
                .orElse(null);
    }

    // --- invariant 3: who was in the meeting ------------------------------------------------------

    /**
     * True when the client's address is a participant's {@code user_email}; false when it is not; null when this
     * meeting's participants cannot be read (Zoom answered 404 or another error for this one meeting), so the
     * caller skips it. A rate limit, timeout or lost permission is the source failing, and propagates.
     */
    private Boolean attended(String accessToken, String uuid, String clientEmail) {
        // Zoom requires a uuid that starts with "/" or contains "//" to be encoded twice; the URI is built here so the
        // bytes sent are exactly these, whatever the template encoder would have done.
        String once = encode(uuid);
        String path = uuid.startsWith("/") || uuid.contains("//") ? encode(once) : once;
        URI uri = URI.create(apiBaseUrl + "/past_meetings/" + path + "/participants?page_size=300");
        ParticipantsResponse response;
        try {
            response = ProviderCalls.call(() -> restClient.get().uri(uri)
                    .headers(headers -> headers.setBearerAuth(accessToken))
                    .retrieve()
                    .body(ParticipantsResponse.class));
        } catch (SourceUnavailableException e) {
            if (e.reason() == Reason.PROVIDER_ERROR) {
                return null;
            }
            throw e;
        }
        if (response == null || response.participants() == null) {
            return Boolean.FALSE;
        }
        return response.participants().stream()
                .anyMatch(person -> person.userEmail() != null && person.userEmail().equalsIgnoreCase(clientEmail));
    }

    // --- the transcript ---------------------------------------------------------------------------

    /** The VTT text, or null when the download link is not Zoom's or the file cannot be had. */
    private String downloadTranscript(String accessToken, String downloadUrl) {
        URI api = URI.create(apiBaseUrl);
        URI uri = trustedDownload(downloadUrl, api);
        if (uri == null) {
            log.warn("zoom transcript skipped: its download link is not on a Zoom host");
            return null;
        }
        ResponseEntity<byte[]> first = ProviderCalls.call(() -> restClient.get().uri(uri)
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .toEntity(byte[].class));
        if (!first.getStatusCode().is3xxRedirection()) {
            return first.getStatusCode().is2xxSuccessful() ? text(first) : null;
        }
        URI target = redirectTarget(uri, first.getHeaders().getLocation(), api);
        if (target == null) {
            log.warn("zoom transcript skipped: its redirect was not to a usable address");
            return null;
        }
        // The presigned URL carries its own authorisation; the Zoom token must not travel to whoever hosts it.
        ResponseEntity<byte[]> second = ProviderCalls.call(() -> restClient.get().uri(target).retrieve().toEntity(byte[].class));
        return second.getStatusCode().is2xxSuccessful() ? text(second) : null;
    }

    private static String text(ResponseEntity<byte[]> response) {
        return response.getBody() == null ? null : new String(response.getBody(), StandardCharsets.UTF_8);
    }

    /**
     * The link as a URI if the Bearer token may be sent to it: https on {@code zoom.us} or a subdomain, or the
     * configured API's own host (which, in the local stand-in, is plain http on loopback). Null otherwise.
     */
    private static URI trustedDownload(String downloadUrl, URI api) {
        URI uri;
        try {
            uri = URI.create(downloadUrl);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
        String host = lower(uri.getHost());
        String scheme = lower(uri.getScheme());
        if (host == null || scheme == null) {
            return null;
        }
        boolean zoomHost = "https".equals(scheme) && (host.equals("zoom.us") || host.endsWith(".zoom.us"));
        boolean apiHost = host.equals(lower(api.getHost())) && scheme.equals(lower(api.getScheme()));
        return zoomHost || apiHost ? uri : null;
    }

    /** Where a redirect leads, if it is somewhere to GET without credentials: https, or the API's own origin. */
    private static URI redirectTarget(URI from, URI location, URI api) {
        if (location == null) {
            return null;
        }
        URI target = from.resolve(location);
        String host = lower(target.getHost());
        String scheme = lower(target.getScheme());
        if (host == null || scheme == null) {
            return null;
        }
        boolean sameOriginAsApi = host.equals(lower(api.getHost())) && scheme.equals(lower(api.getScheme()));
        return "https".equals(scheme) || sameOriginAsApi ? target : null;
    }

    /** The item for one attended meeting, or null when its transcript could not be had or has no speech in it. */
    private static ContextCandidate candidate(Recorded meeting, String vtt) {
        if (vtt == null) {
            return null;
        }
        String speech = speech(vtt);
        if (speech.isBlank()) {
            return null;
        }
        String topic = meeting.topic() == null || meeting.topic().isBlank() ? "(no topic)" : collapse(meeting.topic());
        String link = meeting.shareUrl() == null || meeting.shareUrl().isBlank() || meeting.shareUrl().length() > MAX_URL_CHARACTERS
                ? null : meeting.shareUrl();
        return new ContextCandidate(SourceKind.ZOOM_MEETING_NOTE, meeting.uuid(), meeting.start(),
                header(topic, meeting) + " " + clip(speech, MAX_TRANSCRIPT_CHARACTERS), clip(topic, MAX_TOPIC_CHARACTERS), link);
    }

    /** "Portfolio review - Mon 12 Oct 2026, 10:00 SGT, 27 min." - when it was, so past is told from upcoming. */
    private static String header(String topic, Recorded meeting) {
        ZonedDateTime start = meeting.start().atZone(BANK_ZONE);
        String duration = meeting.duration() == null || meeting.duration() <= 0 ? "" : ", " + meeting.duration() + " min";
        return topic + " - " + DAY.format(start) + ", " + CLOCK.format(start) + " SGT" + duration + ".";
    }

    /**
     * WebVTT as one line of {@code Speaker: text}: the header, cue numbers and timestamps are dropped, and only the
     * text lines that follow a timestamp are kept. One line, because a tool result is read line by line and every
     * line must start with its source tag.
     */
    static String speech(String vtt) {
        List<String> lines = new ArrayList<>();
        boolean inCue = false;
        for (String raw : vtt.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty()) {
                inCue = false;
            } else if (line.contains("-->")) {
                inCue = true;
            } else if (inCue) {
                lines.add(cueText(line));
            }
        }
        return collapse(String.join(" ", lines));
    }

    private static String cueText(String line) {
        Matcher voice = VOICE_TAG.matcher(line);
        String speaker = null;
        String text = line;
        if (voice.find()) {
            speaker = voice.group(1).strip();
            text = line.substring(voice.end());
        }
        text = HtmlUtils.htmlUnescape(MARKUP.matcher(text).replaceAll("")).strip();
        return speaker == null ? text : speaker + ": " + text;
    }

    // --- small helpers ----------------------------------------------------------------------------

    private static Instant earlier(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static String collapse(String text) {
        return WHITESPACE.matcher(text).replaceAll(" ").strip();
    }

    /** At most {@code max} characters, cut at a word boundary and marked with an ellipsis when shortened. */
    private static String clip(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int cut = text.lastIndexOf(' ', max);
        if (cut <= 0) {
            cut = max;
            if (Character.isHighSurrogate(text.charAt(cut - 1))) {
                cut--; // never leave half an emoji at the end
            }
        }
        return text.substring(0, cut) + "…";
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record RecordingsResponse(@JsonProperty("next_page_token") String nextPageToken, List<ZoomMeeting> meetings) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ZoomMeeting(
            String uuid, String topic, @JsonProperty("start_time") String startTime, Integer duration,
            @JsonProperty("share_url") String shareUrl, @JsonProperty("recording_files") List<RecordingFile> recordingFiles) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record RecordingFile(
            @JsonProperty("file_type") String fileType, String status, @JsonProperty("download_url") String downloadUrl) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ParticipantsResponse(List<Participant> participants) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Participant(@JsonProperty("user_email") String userEmail) {
    }
}
