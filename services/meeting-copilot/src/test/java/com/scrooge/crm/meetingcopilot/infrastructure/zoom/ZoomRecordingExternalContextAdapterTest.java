package com.scrooge.crm.meetingcopilot.infrastructure.zoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.context.ContextBudget;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.infrastructure.config.OAuthProperties;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

/**
 * Mocks two boundaries and says so: the HTTP boundary with {@link MockRestServiceServer} (the real Zoom API is never
 * called in the automated suite, and the local stand-in is not used here either) and the Agent's stored connection
 * with a mocked {@link ConnectorConnectionService}. What this proves is the adapter's own behaviour: it reads with the
 * calling Agent's token and nobody else's, only meetings the client attended come back (invariant 3), the token only
 * goes to Zoom, and every way the source can fail is reported rather than hidden. It does not prove that real Zoom
 * answers in these shapes; that is the manual check against a Zoom account with cloud recording and audio transcripts.
 */
class ZoomRecordingExternalContextAdapterTest {

    /** "Now" and, for a prep workspace, the anchor. The 90-day window therefore opens on 2026-07-18. */
    private static final Instant NOW = Instant.parse("2026-10-16T06:00:00Z");
    private static final String CLIENT_EMAIL = "amelia.tan@example.com";
    private static final UUID AGENT = UUID.randomUUID();
    private static final String API = "https://api.zoom.test/v2";
    private static final String BEARER = "Bearer test-zoom-access-token";
    private static final String EMPTY = "{\"page_size\":30,\"meetings\":[]}";
    private static final ContextBudget BUDGET = new ContextBudget(Duration.ofDays(90), Duration.ofDays(14), 15, 40_000);

    private static final String PORTFOLIO_REVIEW = "/zP4mVq8RkOq1x9cT2bLwA==";
    private static final String FOLLOW_UP = "Hq3nWc7uS9mXoT1aZ5eQbg==";
    private static final String STAND_UP = "Kd8pLs2vQ0aYcR4tN6wJhw==";
    /** The same uuids as they appear in a participants path: once encoded, and twice for the one starting with "/". */
    private static final String PORTFOLIO_REVIEW_PATH = "%252FzP4mVq8RkOq1x9cT2bLwA%253D%253D";
    private static final String FOLLOW_UP_PATH = "Hq3nWc7uS9mXoT1aZ5eQbg%3D%3D";
    private static final String STAND_UP_PATH = "Kd8pLs2vQ0aYcR4tN6wJhw%3D%3D";

    private static final String VTT = """
            WEBVTT

            1
            00:00:04.000 --> 00:00:12.000
            Maya Lim: Hi Amelia, this call is recorded.

            2
            00:00:13.000 --> 00:00:17.000
            Amelia Tan: Yes, that's fine.
            """;

    private final ConnectorConnectionService connections = mock(ConnectorConnectionService.class);
    private final RestClient.Builder builder = RestClient.builder();
    // Unordered: a turn makes several independent calls, and what matters is that exactly the expected ones happen.
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
    private final ZoomRecordingExternalContextAdapter adapter = adapter(API, builder.build());

    private ZoomRecordingExternalContextAdapter adapter(String apiBaseUrl, RestClient restClient) {
        OAuthProperties.Provider zoom = new OAuthProperties.Provider(
                "z-client", "test-zoom-client-secret", "https://zoom.test/oauth/authorize", "https://zoom.test/oauth/token",
                "https://zoom.test/oauth/revoke", apiBaseUrl);
        OAuthProperties properties = new OAuthProperties(
                "https://copilot.test", "https://app.test", Base64.getEncoder().encodeToString(new byte[32]), "k1", null, zoom);
        return new ZoomRecordingExternalContextAdapter(restClient, connections, BUDGET, properties, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @BeforeEach
    void theAgentHasConnectedZoom() {
        when(connections.hasConnection(AGENT, ConnectorProvider.ZOOM)).thenReturn(true);
        when(connections.accessToken(AGENT, ConnectorProvider.ZOOM)).thenReturn("test-zoom-access-token");
    }

    // --- request and response builders -------------------------------------------------------------

    /** Zoom's list URL for one slice, as the adapter must ask for it. */
    private static String list(String from, String to) {
        return API + "/users/me/recordings?from=" + from + "&to=" + to + "&page_size=30";
    }

    private void expectList(String from, String to, String json) {
        server.expect(requestTo(list(from, to))).andExpect(method(HttpMethod.GET)).andExpect(header("Authorization", BEARER))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    /** The prep-workspace window: four 30-day slices ending today. Only the third is given content. */
    private void expectSlices(String... thirdSliceMeetings) {
        expectList("2026-07-18", "2026-08-16", EMPTY);
        expectList("2026-08-17", "2026-09-15", EMPTY);
        expectList("2026-09-16", "2026-10-15", page(null, thirdSliceMeetings));
        expectList("2026-10-16", "2026-10-16", EMPTY);
    }

    private static String page(String nextPageToken, String... meetings) {
        return "{\"page_size\":30" + (nextPageToken == null ? "" : ",\"next_page_token\":\"" + nextPageToken + "\"")
                + ",\"meetings\":[" + String.join(",", meetings) + "]}";
    }

    private static String file(String type, String status, String downloadUrl) {
        return "{\"id\":\"f1\",\"file_type\":\"" + type + "\",\"file_extension\":\"VTT\",\"status\":\"" + status
                + "\",\"download_url\":\"" + downloadUrl + "\"}";
    }

    private static String meeting(String uuid, String topic, String startTime, int duration, String... files) {
        return "{\"uuid\":\"" + uuid + "\",\"id\":81230000001,\"topic\":\"" + topic + "\",\"start_time\":\"" + startTime
                + "\",\"duration\":" + duration + ",\"share_url\":\"https://zoom.us/rec/share/" + uuid.hashCode()
                + "\",\"recording_files\":[" + String.join(",", files) + "]}";
    }

    /** A meeting with a finished transcript, downloadable from zoom.us. */
    private static String withTranscript(String uuid, String topic, String startTime, int duration) {
        return meeting(uuid, topic, startTime, duration, file("TRANSCRIPT", "completed", "https://zoom.us/rec/download/" + uuid.hashCode()));
    }

    /** The participants URL for an already-encoded uuid path segment. */
    private static String participantsUrl(String encodedUuid) {
        return API + "/past_meetings/" + encodedUuid + "/participants?page_size=300";
    }

    private void expectParticipants(String encodedUuid, String... emails) {
        StringBuilder people = new StringBuilder();
        for (String email : emails) {
            people.append(people.isEmpty() ? "" : ",").append("{\"name\":\"Someone\",\"user_email\":\"").append(email).append("\"}");
        }
        server.expect(requestTo(participantsUrl(encodedUuid))).andExpect(header("Authorization", BEARER))
                .andRespond(withSuccess("{\"page_size\":300,\"participants\":[" + people + "]}", MediaType.APPLICATION_JSON));
    }

    private void expectDownload(String uuid, String vtt) {
        server.expect(requestTo("https://zoom.us/rec/download/" + uuid.hashCode())).andExpect(header("Authorization", BEARER))
                .andRespond(withSuccess(vtt, MediaType.parseMediaType("text/vtt")));
    }

    private List<ContextCandidate> gather() {
        return adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, NOW);
    }

    // --- availability and credentials -------------------------------------------------------------

    @Test
    void anAgentWhoHasNotConnectedZoomIsNotOfferedItAndNothingIsRead() {
        UUID stranger = UUID.randomUUID();
        when(connections.hasConnection(stranger, ConnectorProvider.ZOOM)).thenReturn(false);
        when(connections.accessToken(stranger, ConnectorProvider.ZOOM))
                .thenThrow(new SourceUnavailableException(Reason.NOT_CONNECTED, "zoom is not connected"));

        assertThat(adapter.isAvailable(stranger)).isFalse();
        assertThat(adapter.isAvailable(AGENT)).isTrue();
        assertThat(adapter.toolName()).isEqualTo("search_zoom");
        assertThatThrownBy(() -> adapter.gather(stranger, UUID.randomUUID(), CLIENT_EMAIL, NOW))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NOT_CONNECTED));
        server.verify(); // no HTTP call at all
    }

    @Test
    void readsWithTheCallingAgentsOwnTokenAndNeverAnotherAgents() {
        UUID otherAgent = UUID.randomUUID();
        expectSlices();

        gather();

        verify(connections).accessToken(AGENT, ConnectorProvider.ZOOM);
        verify(connections, never()).accessToken(eq(otherAgent), any());
        server.verify();
    }

    @Test
    void aClientWithoutAUsableAddressGetsNoNetworkCallAndNoCandidates() {
        for (String unusable : new String[] {"", "  ", null, "a@b.test, c@d.test", "a b@c.test", "a@b.test;c@d.test", "<a@b.test>"}) {
            assertThat(adapter.gather(AGENT, UUID.randomUUID(), unusable, NOW)).as("address " + unusable).isEmpty();
        }
        verify(connections, never()).accessToken(any(), any());
        server.verify();
    }

    // --- the window ------------------------------------------------------------------------------

    @Test
    void theWindowIsReadInThirtyDaySlicesEachInsideZoomsOneMonthLimit() {
        // 90 days back from 2026-10-16 is 2026-07-18: four slices, the last cut at today. Each must be asked for
        // with from/to inside one month or Zoom answers 400.
        expectSlices();

        assertThat(gather()).isEmpty();

        server.verify();
    }

    @Test
    void aMeetingAnchoredInTheFutureNeverAsksForRecordingsAfterToday() {
        // Anchor 2026-10-30: the lookahead would reach 2026-11-13, but nothing has been recorded after now (10-16).
        // Window 2026-08-01 .. 2026-10-16: slices 08-01..08-30, 08-31..09-29, 09-30..10-16.
        expectList("2026-08-01", "2026-08-30", EMPTY);
        expectList("2026-08-31", "2026-09-29", EMPTY);
        expectList("2026-09-30", "2026-10-16", EMPTY);

        assertThat(adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, Instant.parse("2026-10-30T06:00:00Z"))).isEmpty();

        server.verify();
    }

    @Test
    void aWindowThatEndsBeforeItStartsAsksForNothing() {
        // Anchor 2027-03-01: even its lookback (2026-12-01) is after now, so there is nothing recorded to ask for.
        assertThat(adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, Instant.parse("2027-03-01T00:00:00Z"))).isEmpty();

        server.verify();
    }

    @Test
    void aMeetingOutsideTheExactWindowIsDroppedEvenIfZoomsDateRangeReturnedIt() {
        // Zoom filters by whole days, so the first day can hold meetings from before the window opened (06:00Z).
        // No participants call is expected for either: reaching for one fails the test.
        expectSlices(
                withTranscript("too-early", "Before the window", "2026-07-18T01:00:00Z", 10),
                withTranscript("too-late", "After now", "2026-10-16T09:00:00Z", 10));

        assertThat(gather()).isEmpty();

        server.verify();
    }

    @Test
    void aMeetingTheListReturnsTwiceIsReadOnce() {
        String portfolioReview = withTranscript(PORTFOLIO_REVIEW, "Portfolio review", "2026-10-12T02:00:00Z", 27);
        expectList("2026-07-18", "2026-08-16", EMPTY);
        expectList("2026-08-17", "2026-09-15", EMPTY);
        expectList("2026-09-16", "2026-10-15", page(null, portfolioReview));
        expectList("2026-10-16", "2026-10-16", page(null, portfolioReview));
        expectParticipants(PORTFOLIO_REVIEW_PATH, "maya.lim@scrooge.example", CLIENT_EMAIL);
        expectDownload(PORTFOLIO_REVIEW, VTT);

        assertThat(gather()).hasSize(1);

        server.verify();
    }

    @Test
    void aSlicesPagesAreFollowedByTokenButOnlyUpToAHardBound() {
        expectList("2026-07-18", "2026-08-16", EMPTY);
        expectList("2026-08-17", "2026-09-15", EMPTY);
        expectList("2026-10-16", "2026-10-16", EMPTY);
        // Zoom keeps handing out a next page: five requests for the slice, never a sixth (a sixth is "no further
        // requests expected" and fails the test).
        server.expect(ExpectedCount.times(5), request -> assertThat(request.getURI().toString())
                        .startsWith(list("2026-09-16", "2026-10-15")))
                .andRespond(withSuccess(page("page-token-2"), MediaType.APPLICATION_JSON));

        assertThat(gather()).isEmpty();

        server.verify();
    }

    @Test
    void theNextPageTokenIsSentEncodedOnTheNextRequest() {
        expectList("2026-07-18", "2026-08-16", EMPTY);
        expectList("2026-08-17", "2026-09-15", EMPTY);
        expectList("2026-10-16", "2026-10-16", EMPTY);
        expectList("2026-09-16", "2026-10-15", page("a+b=c/d"));
        server.expect(requestTo(list("2026-09-16", "2026-10-15") + "&next_page_token=a%2Bb%3Dc%2Fd"))
                .andRespond(withSuccess(EMPTY, MediaType.APPLICATION_JSON));

        assertThat(gather()).isEmpty();

        server.verify();
    }

    // --- which recordings count --------------------------------------------------------------------

    @Test
    void onlyMeetingsWithACompletedTranscriptFileAreConsidered() {
        expectSlices(
                meeting("video-only", "Video only", "2026-10-12T02:00:00Z", 10, file("MP4", "completed", "https://zoom.us/rec/download/v")),
                meeting("still-processing", "Processing", "2026-10-13T02:00:00Z", 10, file("TRANSCRIPT", "processing", "https://zoom.us/rec/download/p")),
                meeting("no-files", "No files", "2026-10-13T03:00:00Z", 10),
                withTranscript(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14));
        expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
        expectDownload(FOLLOW_UP, VTT);

        assertThat(gather()).extracting(ContextCandidate::sourceRef).containsExactly(FOLLOW_UP);

        server.verify();
    }

    // --- invariant 3: the client must have been there ---------------------------------------------

    @Test
    void aMeetingTheClientDidNotAttendIsExcludedEvenIfItsTopicAndTranscriptMentionThem() {
        expectSlices(
                withTranscript(STAND_UP, "Team stand-up about Amelia Tan", "2026-10-15T01:00:00Z", 9),
                withTranscript(FOLLOW_UP, "Fixed deposit follow-up", "2026-10-14T08:00:00Z", 14));
        expectParticipants(STAND_UP_PATH, "maya.lim@scrooge.example", "ben.koh@scrooge.example");
        expectParticipants(FOLLOW_UP_PATH, "maya.lim@scrooge.example", CLIENT_EMAIL);
        expectDownload(FOLLOW_UP, VTT); // the stand-up is never downloaded

        assertThat(gather()).extracting(ContextCandidate::sourceRef).containsExactly(FOLLOW_UP);

        server.verify();
    }

    @Test
    void theAddressMatchIgnoresCaseButNeverMatchesALookalike() {
        expectSlices(
                withTranscript(FOLLOW_UP, "Loud address", "2026-10-14T08:00:00Z", 14),
                withTranscript(STAND_UP, "Lookalike", "2026-10-15T01:00:00Z", 9));
        // ALLOW: the same address in other letters.
        expectParticipants(FOLLOW_UP_PATH, "AMELIA.TAN@Example.COM");
        // DENY: an address that merely contains the client's, or differs by one letter, is someone else.
        expectParticipants(STAND_UP_PATH, "xamelia.tan@example.com", "amelia.tan@example.co", "amelia.tan@example.com.evil.test");
        expectDownload(FOLLOW_UP, VTT);

        assertThat(gather()).extracting(ContextCandidate::sourceRef).containsExactly(FOLLOW_UP);

        server.verify();
    }

    @Test
    void aSlashLeadingOrDoubleSlashUuidIsEncodedTwiceAndAnyOtherIsEncodedOnce() {
        expectSlices(
                withTranscript(PORTFOLIO_REVIEW, "Slash first", "2026-10-12T02:00:00Z", 27),
                withTranscript("ab//cd==", "Double slash inside", "2026-10-13T02:00:00Z", 10),
                withTranscript(FOLLOW_UP, "Plain", "2026-10-14T08:00:00Z", 14));
        expectParticipants(PORTFOLIO_REVIEW_PATH, CLIENT_EMAIL);
        expectParticipants("ab%252F%252Fcd%253D%253D", CLIENT_EMAIL);
        expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
        expectDownload(PORTFOLIO_REVIEW, VTT);
        expectDownload("ab//cd==", VTT);
        expectDownload(FOLLOW_UP, VTT);

        assertThat(gather()).hasSize(3);

        server.verify();
    }

    @Test
    void aMeetingWhoseParticipantsCannotBeReadIsSkippedAndTheRestStillComeBack() {
        expectSlices(
                withTranscript(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14),
                withTranscript(PORTFOLIO_REVIEW, "Portfolio review", "2026-10-12T02:00:00Z", 27));
        // Zoom's "not this account's meeting": 404 with code 3001.
        server.expect(requestTo(participantsUrl(FOLLOW_UP_PATH))).andRespond(withStatus(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON).body("{\"code\":3001,\"message\":\"Meeting does not exist\"}"));
        expectParticipants(PORTFOLIO_REVIEW_PATH, CLIENT_EMAIL);
        expectDownload(PORTFOLIO_REVIEW, VTT);

        assertThat(gather()).extracting(ContextCandidate::sourceRef).containsExactly(PORTFOLIO_REVIEW);

        server.verify();
    }

    @Test
    void ifNoMeetingsParticipantsCanBeReadThatIsZoomFailingNotAClientWithNoMeetings() {
        expectSlices(withTranscript(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14));
        server.expect(requestTo(participantsUrl(FOLLOW_UP_PATH))).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(this::gather)
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PROVIDER_ERROR));
    }

    @Test
    void aLostPermissionWhileReadingParticipantsIsTheSourceFailingNotOneMeetingBeingSkipped() {
        expectSlices(withTranscript(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14));
        server.expect(requestTo(participantsUrl(FOLLOW_UP_PATH))).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(this::gather)
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PERMISSION_MISSING));
    }

    // --- how many ---------------------------------------------------------------------------------

    @Test
    void theNewestThreeAttendedMeetingsComeBackNewestFirstAndOlderOnesAreNeverEvenChecked() {
        expectSlices(
                withTranscript("m1", "Oldest", "2026-10-08T02:00:00Z", 10),
                withTranscript("m2", "Second oldest", "2026-10-09T02:00:00Z", 10),
                withTranscript("m3", "Third newest", "2026-10-12T02:00:00Z", 10),
                withTranscript("m4", "Second newest", "2026-10-13T02:00:00Z", 10),
                withTranscript("m5", "Newest", "2026-10-14T02:00:00Z", 10));
        for (String uuid : new String[] {"m5", "m4", "m3"}) {
            expectParticipants(uuid, CLIENT_EMAIL);
            expectDownload(uuid, VTT);
        }

        List<ContextCandidate> found = gather();

        assertThat(found).extracting(ContextCandidate::sourceRef).containsExactly("m5", "m4", "m3");
        server.verify(); // m1 and m2 have no expectations: asking about them would have failed the test
    }

    @Test
    void atMostTwentyFiveMeetingsAreCheckedForTheClientSoATurnStaysABoundedNumberOfCalls() {
        String[] meetings = new String[30];
        for (int i = 0; i < meetings.length; i++) {
            meetings[i] = withTranscript("other-" + i, "Someone else " + i, "2026-10-%02dT02:00:00Z".formatted(1 + i % 14), 10);
        }
        expectSlices(meetings);
        server.expect(ExpectedCount.times(25), request -> assertThat(request.getURI().getPath()).contains("/past_meetings/"))
                .andRespond(withSuccess("{\"participants\":[{\"user_email\":\"someone@else.test\"}]}", MediaType.APPLICATION_JSON));

        assertThat(gather()).isEmpty();

        server.verify();
    }

    // --- what an item looks like -------------------------------------------------------------------

    @Test
    void anItemSaysWhatTheMeetingWasWhenItWasInSingaporeTimeAndHowLongAndCarriesRealLinks() {
        expectSlices(withTranscript(PORTFOLIO_REVIEW, "[CS301 TEST] Portfolio review - Amelia Tan", "2026-10-12T02:00:00Z", 27));
        expectParticipants(PORTFOLIO_REVIEW_PATH, "maya.lim@scrooge.example", CLIENT_EMAIL);
        expectDownload(PORTFOLIO_REVIEW, VTT);

        ContextCandidate item = gather().get(0);

        assertThat(item.sourceKind()).isEqualTo(SourceKind.ZOOM_MEETING_NOTE);
        assertThat(item.sourceRef()).isEqualTo(PORTFOLIO_REVIEW);
        assertThat(item.occurredAt()).isEqualTo(Instant.parse("2026-10-12T02:00:00Z"));
        assertThat(item.title()).isEqualTo("[CS301 TEST] Portfolio review - Amelia Tan");
        assertThat(item.content()).isEqualTo("[CS301 TEST] Portfolio review - Amelia Tan - Mon 12 Oct 2026, 10:00 SGT, 27 min. "
                + "Maya Lim: Hi Amelia, this call is recorded. Amelia Tan: Yes, that's fine.")
                .doesNotContain("\n");
        assertThat(item.sourceUrl()).startsWith("https://zoom.us/rec/share/");
        server.verify();
    }

    @Test
    void anOverlongTopicIsClippedForTheTitleColumnAndAnOverlongShareLinkIsDroppedNotCut() {
        String longTopic = "topic ".repeat(100).strip();
        String longLink = "https://zoom.us/rec/share/" + "x".repeat(600);
        expectSlices(meeting(FOLLOW_UP, longTopic, "2026-10-14T08:00:00Z", 14, file("TRANSCRIPT", "completed", "https://zoom.us/rec/download/" + FOLLOW_UP.hashCode()))
                .replaceFirst("\"share_url\":\"[^\"]*\"", "\"share_url\":\"" + longLink + "\""));
        expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
        expectDownload(FOLLOW_UP, VTT);

        ContextCandidate item = gather().get(0);

        assertThat(item.title()).hasSizeLessThanOrEqualTo(255).endsWith("…");
        assertThat(item.sourceUrl()).isNull();
    }

    @Test
    void aLongTranscriptIsCutAtAWordBoundaryAndMarkedAsShortened() {
        String cues = "WEBVTT\n\n1\n00:00:01.000 --> 00:00:09.000\nMaya Lim: " + "word ".repeat(3000) + "\n";
        expectSlices(withTranscript(FOLLOW_UP, "Long", "2026-10-14T08:00:00Z", 14));
        expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
        expectDownload(FOLLOW_UP, cues);

        String content = gather().get(0).content();

        String transcript = content.substring(content.indexOf("min. ") + "min. ".length());
        assertThat(transcript).hasSizeLessThanOrEqualTo(6001).endsWith("word…");
        assertThat(transcript.substring(0, transcript.length() - 1)).as("cut between words, not through one").endsWith("word");
    }

    @Test
    void aTranscriptWithNoSpeechInItProducesNoItem() {
        expectSlices(withTranscript(FOLLOW_UP, "Silent", "2026-10-14T08:00:00Z", 14));
        expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
        expectDownload(FOLLOW_UP, "WEBVTT\n\n");

        assertThat(gather()).isEmpty();
    }

    // --- WebVTT parsing --------------------------------------------------------------------------

    @Test
    void webVttBecomesSpeakerLinesWithoutTheHeaderCueNumbersTimestampsOrBlankLines() {
        assertThat(ZoomRecordingExternalContextAdapter.speech(VTT))
                .isEqualTo("Maya Lim: Hi Amelia, this call is recorded. Amelia Tan: Yes, that's fine.");
    }

    @Test
    void webVttVoiceTagsNotesMultilineCuesAndEntitiesAreHandled() {
        String vtt = "﻿WEBVTT - a transcript\r\n\r\nNOTE this is not speech\r\nand neither is this\r\n\r\n"
                + "STYLE\r\n::cue { color: red }\r\n\r\n"
                + "cue-1\r\n00:00:01.000 --> 00:00:04.000 align:start\r\n<v Maya Lim>Fees &amp; charges,</v>\r\nas discussed.\r\n\r\n"
                + "cue-2\r\n00:00:05.000 --> 00:00:06.000\r\n<v.loud Amelia Tan><i>Fine</i>, thanks.</v>\r\n";

        assertThat(ZoomRecordingExternalContextAdapter.speech(vtt))
                .isEqualTo("Maya Lim: Fees & charges, as discussed. Amelia Tan: Fine, thanks.");
    }

    // --- the token goes only to Zoom ---------------------------------------------------------------

    @Test
    void zoomsRedirectToAPresignedUrlIsFollowedOnceAndWithoutTheTokenNeverBeforeItsAskedWithIt() {
        expectSlices(withTranscript(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14));
        expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
        server.expect(requestTo("https://zoom.us/rec/download/" + FOLLOW_UP.hashCode())).andExpect(header("Authorization", BEARER))
                .andRespond(withStatus(HttpStatus.FOUND).location(URI.create("https://files.cdn.test/signed/abc?sig=test-signature")));
        server.expect(requestTo("https://files.cdn.test/signed/abc?sig=test-signature")).andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess(VTT, MediaType.parseMediaType("text/vtt")));

        assertThat(gather()).extracting(ContextCandidate::content).singleElement().asString().contains("Amelia Tan: Yes, that's fine.");

        server.verify();
    }

    @Test
    void aRedirectIsFollowedOnlyOnceSoARedirectLoopCannotHoldATurnOpen() {
        expectSlices(withTranscript(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14));
        expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
        server.expect(requestTo("https://zoom.us/rec/download/" + FOLLOW_UP.hashCode()))
                .andRespond(withStatus(HttpStatus.FOUND).location(URI.create("https://files.cdn.test/hop-1")));
        server.expect(requestTo("https://files.cdn.test/hop-1")).andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withStatus(HttpStatus.FOUND).location(URI.create("https://files.cdn.test/hop-2")));

        assertThat(gather()).isEmpty(); // no hop-2 expectation: a second hop would fail the test

        server.verify();
    }

    @Test
    void aRedirectToPlainHttpOrNowhereIsNotFollowed() {
        for (String location : new String[] {"http://169.254.169.254/latest/meta-data", "ftp://files.cdn.test/x", "file:///etc/passwd"}) {
            server.reset();
            expectSlices(withTranscript(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14));
            expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
            server.expect(requestTo("https://zoom.us/rec/download/" + FOLLOW_UP.hashCode()))
                    .andRespond(withStatus(HttpStatus.FOUND).location(URI.create(location)));

            assertThat(gather()).as("redirect to " + location).isEmpty();
        }
        // A 302 with no Location at all.
        server.reset();
        expectSlices(withTranscript(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14));
        expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
        server.expect(requestTo("https://zoom.us/rec/download/" + FOLLOW_UP.hashCode())).andRespond(withStatus(HttpStatus.FOUND));
        assertThat(gather()).isEmpty();
    }

    @Test
    void aDownloadLinkOnAnyHostButZoomsIsNeverFetchedSoTheTokenNeverLeaves() {
        // Every one of these would be fetched with the Bearer token if the host check were looser. None has an
        // expectation, so a request to any of them fails the test.
        List<String> untrusted = List.of(
                "https://evil.example/zoom.us/rec/download/1",
                "https://zoom.us.evil.example/rec/download/1",
                "https://notzoom.us/rec/download/1",
                "http://zoom.us/rec/download/1",
                "https://user@evil.example/rec/download/1",
                "ftp://zoom.us/rec/download/1",
                "not a url");
        for (String link : untrusted) {
            server.reset();
            expectSlices(meeting(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14, file("TRANSCRIPT", "completed", link)));
            expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);

            assertThat(gather()).as("download link " + link).isEmpty();
            server.verify();
        }
    }

    @Test
    void zoomDotUsAndItsSubdomainsAreTrustedForTheDownload() {
        for (String host : new String[] {"zoom.us", "us02web.zoom.us", "ZOOM.US"}) {
            server.reset();
            expectSlices(meeting(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14, file("TRANSCRIPT", "completed", "https://" + host + "/rec/download/1")));
            expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
            server.expect(requestTo("https://" + host + "/rec/download/1")).andExpect(header("Authorization", BEARER))
                    .andRespond(withSuccess(VTT, MediaType.parseMediaType("text/vtt")));

            assertThat(gather()).as("host " + host).hasSize(1);
            server.verify();
        }
    }

    @Test
    void theConfiguredApiHostIsTrustedEvenOnLoopbackHttpWhichIsHowTheLocalStandInIsReached() {
        RestClient.Builder standInBuilder = RestClient.builder();
        MockRestServiceServer standIn = MockRestServiceServer.bindTo(standInBuilder).ignoreExpectOrder(true).build();
        ZoomRecordingExternalContextAdapter local = adapter("http://127.0.0.1:9098/v2", standInBuilder.build());
        String base = "http://127.0.0.1:9098/v2";
        for (String slice : new String[] {"from=2026-07-18&to=2026-08-16", "from=2026-08-17&to=2026-09-15", "from=2026-10-16&to=2026-10-16"}) {
            standIn.expect(requestTo(base + "/users/me/recordings?" + slice + "&page_size=30")).andRespond(withSuccess(EMPTY, MediaType.APPLICATION_JSON));
        }
        standIn.expect(requestTo(base + "/users/me/recordings?from=2026-09-16&to=2026-10-15&page_size=30")).andRespond(withSuccess(
                page(null, meeting(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14,
                        file("TRANSCRIPT", "completed", "http://127.0.0.1:9098/rec/download/abc"))), MediaType.APPLICATION_JSON));
        standIn.expect(requestTo(base + "/past_meetings/" + FOLLOW_UP_PATH + "/participants?page_size=300"))
                .andRespond(withSuccess("{\"participants\":[{\"user_email\":\"" + CLIENT_EMAIL + "\"}]}", MediaType.APPLICATION_JSON));
        standIn.expect(requestTo("http://127.0.0.1:9098/rec/download/abc")).andExpect(header("Authorization", BEARER))
                .andRespond(withStatus(HttpStatus.FOUND).location(URI.create("/rec/file/signed-1")));
        standIn.expect(requestTo("http://127.0.0.1:9098/rec/file/signed-1")).andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess(VTT, MediaType.parseMediaType("text/vtt")));

        assertThat(local.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, NOW)).hasSize(1);

        standIn.verify();
    }

    // --- failure handling: reported as unavailable, never as "no meetings" --------------------------

    @Test
    void aConnectionThatNeedsReconnectingIsReportedAsSuchAndNothingIsRead() {
        when(connections.accessToken(AGENT, ConnectorProvider.ZOOM))
                .thenThrow(new SourceUnavailableException(Reason.NEEDS_REAUTH, "zoom needs reconnecting"));

        assertThatThrownBy(this::gather)
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NEEDS_REAUTH));
        server.verify();
    }

    @Test
    void everyWayZoomCanFailIsAnUnavailableSourceWithAnAgentSafeReason() {
        record Case(ResponseCreator response, Reason reason) {
        }
        for (Case c : List.of(
                new Case(withStatus(HttpStatus.FORBIDDEN), Reason.PERMISSION_MISSING),
                new Case(withStatus(HttpStatus.UNAUTHORIZED), Reason.PERMISSION_MISSING),
                new Case(withStatus(HttpStatus.BAD_REQUEST).body("{\"code\":300,\"message\":\"secret detail amelia.tan@example.com\"}"), Reason.PROVIDER_ERROR),
                new Case(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("{\"message\":\"secret detail amelia.tan@example.com\"}"), Reason.PROVIDER_ERROR),
                new Case(withException(new IOException("connect timed out to amelia.tan@example.com")), Reason.TIMED_OUT))) {
            server.reset();
            server.expect(requestTo(list("2026-07-18", "2026-08-16"))).andRespond(c.response());

            assertThatThrownBy(this::gather)
                    .as(c.reason().name())
                    .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                        assertThat(e.reason()).isEqualTo(c.reason());
                        // The client's address, the token and Zoom's body never reach logs or audit events.
                        assertThat(e.getMessage()).doesNotContain("amelia.tan@example.com").doesNotContain("test-zoom-access-token");
                    });
        }
    }

    @Test
    void aRateLimitIsRetriedOnceAndTheReadThenSucceeds() {
        server.expect(requestTo(list("2026-07-18", "2026-08-16"))).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "0"));
        expectSlices();

        assertThat(gather()).isEmpty();

        server.verify();
    }

    @Test
    void aRateLimitThatPersistsDegradesToRateLimitedInsteadOfHangingTheTurn() {
        server.expect(ExpectedCount.times(2), requestTo(list("2026-07-18", "2026-08-16")))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "0"));

        assertThatThrownBy(this::gather)
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.RATE_LIMITED));
        server.verify();
    }

    @Test
    void aDownloadThatFailsIsReportedNotSilentlyDropped() {
        expectSlices(withTranscript(FOLLOW_UP, "Follow-up", "2026-10-14T08:00:00Z", 14));
        expectParticipants(FOLLOW_UP_PATH, CLIENT_EMAIL);
        server.expect(requestTo("https://zoom.us/rec/download/" + FOLLOW_UP.hashCode())).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(this::gather)
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PROVIDER_ERROR));
    }

    @Test
    void aZoomClientWithNoApiBaseUrlIsReportedAsNotAvailableHereRatherThanCallingNowhere() {
        OAuthProperties.Provider unset = new OAuthProperties.Provider(null, null, null, null, null, null);
        OAuthProperties properties = new OAuthProperties(null, null, Base64.getEncoder().encodeToString(new byte[32]), "k1", null, unset);
        ZoomRecordingExternalContextAdapter unconfigured = new ZoomRecordingExternalContextAdapter(
                builder.build(), connections, BUDGET, properties, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> unconfigured.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, NOW))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NOT_CONNECTED));
        server.verify();
    }
}
