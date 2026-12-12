package com.scrooge.crm.meetingcopilot.infrastructure.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorAuthorizationPort.RefreshedAccess;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorAuthorizationPort.TokenGrant;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorException;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.context.ContextBudget;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.infrastructure.config.OAuthProperties;
import com.scrooge.crm.meetingcopilot.infrastructure.zoom.ZoomRecordingExternalContextAdapter;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The REAL OAuth adapter and the REAL Zoom adapter against the REAL local stand-in ({@code dev/server.mjs}) over
 * loopback HTTP, with nothing in between mocked but the Agent's stored connection. This is what shows the stand-in
 * speaks the shapes the adapters were written for (Basic auth, PKCE, refresh rotation, a 302 to a presigned URL that
 * refuses a second credential, double-encoded uuids), so "works against the stand-in" means the same code can
 * work against zoom.us. It does not show that zoom.us itself accepts these requests: that is the manual check
 * with a Zoom account that has cloud recording and audio transcripts.
 *
 * <p>Skipped, loudly, when node is not on the PATH.
 */
class ZoomStandInTest {

    private static final Path DEV_SERVER = Path.of("").toAbsolutePath().resolve("dev/server.mjs");
    private static final String CLIENT_ID = "test-zoom-client-id";
    private static final String CLIENT_SECRET = "test-zoom-client-secret";
    private static final String AMELIA = "amelia.tan.dev-seed@example.invalid";
    private static final String MARCUS = "marcus.lee.dev-seed@example.invalid";
    /** The seed's meetings are in October 2026; "now" is the 16th, so the 90-day window reaches back to 18 July. */
    private static final Instant NOW = Instant.parse("2026-10-16T06:00:00Z");
    private static final UUID MAYA = UUID.randomUUID();
    private static final UUID BEN = UUID.randomUUID();
    private static final HttpClient BROWSER = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    private static Process standIn;
    private static int identityPort;
    private static int zoomPort;
    private static OAuthConnectorAuthorizationAdapter oauth;
    private static ConnectorConnectionService connections;
    private static ZoomRecordingExternalContextAdapter zoom;

    private record SignIn(String code, String verifier) {
    }

    @BeforeAll
    static void startTheStandInAndWireTheRealAdapters() throws Exception {
        assumeTrue(Files.exists(DEV_SERVER), "dev/server.mjs not present");
        assumeTrue(nodeIsAvailable(), "node is not on the PATH: the Zoom stand-in check is skipped, NOT passed");

        identityPort = freePort();
        zoomPort = freePort();
        Path log = Files.createTempFile("zoom-stand-in", ".log");
        ProcessBuilder builder = new ProcessBuilder("node", DEV_SERVER.toString()).redirectErrorStream(true).redirectOutput(log.toFile());
        Map<String, String> env = builder.environment();
        env.put("STAND_IN_IDENTITY_PORT", String.valueOf(identityPort));
        env.put("STAND_IN_USER_PORT", String.valueOf(freePort()));
        env.put("STAND_IN_CLIENT_PORT", String.valueOf(freePort()));
        env.put("STAND_IN_ACCOUNT_PORT", String.valueOf(freePort()));
        env.put("STAND_IN_TRANSACTION_PORT", String.valueOf(freePort()));
        env.put("STAND_IN_ZOOM_PORT", String.valueOf(zoomPort));
        env.put("CRM_COPILOT_ZOOM_CLIENT_ID", CLIENT_ID);
        env.put("CRM_COPILOT_ZOOM_CLIENT_SECRET", CLIENT_SECRET);
        env.put("DEV_CLIENT_EMAIL", AMELIA);
        standIn = builder.start();

        boolean up = false;
        for (int attempt = 0; attempt < 60 && !up; attempt++) {
            try {
                BROWSER.send(HttpRequest.newBuilder(zoomUrl("/v2/users/me")).build(), HttpResponse.BodyHandlers.discarding());
                up = true;
            } catch (IOException notYet) {
                Thread.sleep(250);
            }
        }
        if (!up) {
            throw new IllegalStateException("zoom stand-in did not start; log: " + Files.readString(log));
        }

        OAuthProperties.Provider provider = new OAuthProperties.Provider(CLIENT_ID, CLIENT_SECRET,
                zoomUrl("/oauth/authorize").toString(), zoomUrl("/oauth/token").toString(), zoomUrl("/oauth/revoke").toString(),
                zoomUrl("/v2").toString());
        OAuthProperties properties = new OAuthProperties("http://127.0.0.1:8084", "http://localhost:5173",
                Base64.getEncoder().encodeToString(new byte[32]), "k1", null, provider);
        // The same RestClient the service uses for providers: short timeouts, and no redirect following.
        RestClient restClient = new ConnectorRestClientConfig().providerRestClient(RestClient.builder());
        oauth = new OAuthConnectorAuthorizationAdapter(restClient, properties, Clock.systemUTC());
        connections = mock(ConnectorConnectionService.class);
        when(connections.hasConnection(MAYA, ConnectorProvider.ZOOM)).thenReturn(true);
        when(connections.hasConnection(BEN, ConnectorProvider.ZOOM)).thenReturn(true);
        zoom = new ZoomRecordingExternalContextAdapter(restClient, connections,
                new ContextBudget(Duration.ofDays(90), Duration.ofDays(14), 15, 40_000), properties, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterAll
    static void stopTheStandIn() {
        if (standIn != null) {
            standIn.destroyForcibly();
        }
    }

    // --- the connect flow ---------------------------------------------------------------------------

    @Test
    void signingInAsMayaGrantsTheThreeScopesAndLabelsTheConnectionWithHerZoomEmail() throws Exception {
        SignIn signIn = signIn("maya");

        TokenGrant grant = oauth.exchangeCode(ConnectorProvider.ZOOM, signIn.code(), signIn.verifier());

        assertThat(grant.grantedScopes()).containsExactlyInAnyOrder(
                "cloud_recording:read:list_user_recordings", "meeting:read:list_past_participants", "user:read:user");
        assertThat(grant.accountLabel()).isEqualTo("maya.lim@scrooge.example");
        assertThat(grant.refreshToken()).startsWith("stand-in-zoom-refresh-");
    }

    @Test
    void anAuthorizationCodeWorksOnceAndOnlyWithThePkceVerifierItWasIssuedFor() throws Exception {
        SignIn first = signIn("maya");
        // DENY: the right code with someone else's verifier is refused, and burns the code.
        assertThatThrownBy(() -> oauth.exchangeCode(ConnectorProvider.ZOOM, first.code(), "not-the-verifier-it-was-issued-for"))
                .isInstanceOf(ConnectorException.RejectedException.class);
        assertThatThrownBy(() -> oauth.exchangeCode(ConnectorProvider.ZOOM, first.code(), first.verifier()))
                .isInstanceOf(ConnectorException.RejectedException.class);

        // ALLOW: a fresh code with its own verifier.
        SignIn second = signIn("maya");
        assertThat(oauth.exchangeCode(ConnectorProvider.ZOOM, second.code(), second.verifier()).refreshToken()).isNotBlank();
    }

    @Test
    void pressingDenyRedirectsBackWithAnErrorAndNoCode() throws Exception {
        URI authorize = oauth.authorizationUrl(ConnectorProvider.ZOOM, "state-deny", challengeFor("any-verifier"));

        HttpResponse<String> decision = decide(authorize, "deny");

        assertThat(decision.statusCode()).isEqualTo(302);
        Map<String, String> query = query(URI.create(decision.headers().firstValue("location").orElseThrow()));
        assertThat(query).containsEntry("error", "access_denied").containsEntry("state", "state-deny").doesNotContainKey("code");
    }

    @Test
    void theStandInOnlyRedirectsToTheDevelopersOwnMachine() throws Exception {
        URI authorize = UriComponentsBuilder.fromUri(oauth.authorizationUrl(ConnectorProvider.ZOOM, "s", challengeFor("v")))
                .replaceQueryParam("redirect_uri", "https://evil.example/callback").build().toUri();

        assertThat(BROWSER.send(HttpRequest.newBuilder(authorize).build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
        assertThat(decide(authorize, "maya").statusCode()).isEqualTo(400);
    }

    @Test
    void refreshingRotatesTheRefreshTokenAndTheOldOneIsDeadAfterwards() throws Exception {
        SignIn signIn = signIn("maya");
        TokenGrant grant = oauth.exchangeCode(ConnectorProvider.ZOOM, signIn.code(), signIn.verifier());

        RefreshedAccess refreshed = oauth.refresh(ConnectorProvider.ZOOM, grant.refreshToken());

        assertThat(refreshed.accessToken()).startsWith("stand-in-zoom-access-");
        assertThat(refreshed.rotatedRefreshToken()).isNotBlank().isNotEqualTo(grant.refreshToken());
        // Zoom's rule, and the reason the rotated token must be stored: the old one no longer works.
        assertThatThrownBy(() -> oauth.refresh(ConnectorProvider.ZOOM, grant.refreshToken()))
                .isInstanceOf(ConnectorException.RevokedException.class);
        assertThat(oauth.refresh(ConnectorProvider.ZOOM, refreshed.rotatedRefreshToken()).accessToken()).isNotBlank();
    }

    @Test
    void revokingEndsTheWholeAuthorizationAccessTokenIncluded() throws Exception {
        SignIn signIn = signIn("maya");
        TokenGrant grant = oauth.exchangeCode(ConnectorProvider.ZOOM, signIn.code(), signIn.verifier());
        RefreshedAccess live = oauth.refresh(ConnectorProvider.ZOOM, grant.refreshToken());
        UUID agent = UUID.randomUUID();
        when(connections.accessToken(agent, ConnectorProvider.ZOOM)).thenReturn(live.accessToken());
        assertThat(zoom.gather(agent, UUID.randomUUID(), AMELIA, NOW)).isNotEmpty();

        oauth.revoke(ConnectorProvider.ZOOM, live.rotatedRefreshToken());

        assertThatThrownBy(() -> zoom.gather(agent, UUID.randomUUID(), AMELIA, NOW))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PERMISSION_MISSING));
        assertThatThrownBy(() -> oauth.refresh(ConnectorProvider.ZOOM, live.rotatedRefreshToken()))
                .isInstanceOf(ConnectorException.RevokedException.class);
    }

    // --- reading the transcripts --------------------------------------------------------------------

    @Test
    void mayaGetsAmeliasTwoRecordedMeetingsNewestFirstAndNothingElse() throws Exception {
        connectAs(MAYA, "maya");

        List<ContextCandidate> found = zoom.gather(MAYA, UUID.randomUUID(), AMELIA, NOW);

        // Not the stand-up that merely mentions her, not Daniel Ong's meeting, not the June meeting outside the window,
        // and not Ben's meeting with Marcus Lee.
        assertThat(found).extracting(ContextCandidate::sourceRef)
                .containsExactly("Hq3nWc7uS9mXoT1aZ5eQbg==", "/zP4mVq8RkOq1x9cT2bLwA==");
        ContextCandidate followUp = found.get(0);
        assertThat(followUp.occurredAt()).isEqualTo(Instant.parse("2026-10-14T08:00:00Z"));
        assertThat(followUp.content())
                .startsWith("[CS301 TEST] Fixed deposit follow-up - Amelia Tan - Wed 14 Oct 2026, 16:00 SGT, 14 min. ")
                .contains("Maya Lim: Hi Amelia, same as last time, this call is recorded.")
                .contains("Amelia Tan: Back to savings, please.")
                .doesNotContain("\n").doesNotContain("-->").doesNotContain("WEBVTT");
        ContextCandidate review = found.get(1);
        assertThat(review.content())
                .startsWith("[CS301 TEST] Portfolio review - Amelia Tan - Mon 12 Oct 2026, 10:00 SGT, 27 min. ")
                .contains("Amelia Tan: Right. I said twenty thousand in my email");
        assertThat(found).allSatisfy(item -> {
            assertThat(item.title()).startsWith("[CS301 TEST]");
            assertThat(item.sourceUrl()).startsWith("http://127.0.0.1:" + zoomPort + "/rec/share/");
            assertThat(item.content()).doesNotContain("Daniel").doesNotContain("Team stand-up").doesNotContain("Account opening");
        });
    }

    @Test
    void benGetsOnlyHisOwnMeetingAndNeverMayasEvenForAClientMayaMet() throws Exception {
        connectAs(BEN, "ben");

        assertThat(zoom.gather(BEN, UUID.randomUUID(), MARCUS, NOW)).extracting(ContextCandidate::sourceRef)
                .containsExactly("Zx9yWv8uT7sR6qP5oN4mLk==");
        // DENY: Amelia met Maya, not Ben, so with Ben's own connection there is nothing for her.
        assertThat(zoom.gather(BEN, UUID.randomUUID(), AMELIA, NOW)).isEmpty();
    }

    @Test
    void aZoomOutageIsReportedAsUnavailableNeverAsNoMeetings() throws Exception {
        connectAs(MAYA, "maya");
        setZoomFault("unavailable");
        try {
            assertThatThrownBy(() -> zoom.gather(MAYA, UUID.randomUUID(), AMELIA, NOW))
                    .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PROVIDER_ERROR));
        } finally {
            setZoomFault("ok");
        }
        assertThat(zoom.gather(MAYA, UUID.randomUUID(), AMELIA, NOW)).hasSize(2);
    }

    // --- helpers ----------------------------------------------------------------------------------

    private static void connectAs(UUID agent, String persona) throws Exception {
        SignIn signIn = signIn(persona);
        TokenGrant grant = oauth.exchangeCode(ConnectorProvider.ZOOM, signIn.code(), signIn.verifier());
        when(connections.accessToken(agent, ConnectorProvider.ZOOM))
                .thenReturn(oauth.refresh(ConnectorProvider.ZOOM, grant.refreshToken()).accessToken());
    }

    /** Plays the Agent's browser: opens the authorize URL, clicks the persona's button, and reads the code off the redirect. */
    private static SignIn signIn(String persona) throws Exception {
        String verifier = randomVerifier();
        URI authorize = oauth.authorizationUrl(ConnectorProvider.ZOOM, "state-" + persona, challengeFor(verifier));

        HttpResponse<String> page = BROWSER.send(HttpRequest.newBuilder(authorize).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("<title>Zoom stand-in — local dev, not real Zoom</title>").contains("Sign in as Maya Lim")
                .contains("Sign in as Ben Koh").contains("Deny");

        HttpResponse<String> decision = decide(authorize, persona);
        assertThat(decision.statusCode()).isEqualTo(302);
        Map<String, String> query = query(URI.create(decision.headers().firstValue("location").orElseThrow()));
        assertThat(query).containsEntry("state", "state-" + persona);
        assertThat(decision.headers().firstValue("location").orElseThrow()).startsWith("http://127.0.0.1:8084/api/v1/connectors/zoom/callback?");
        return new SignIn(query.get("code"), verifier);
    }

    /** The page's form posts the authorize request's own parameters back, plus which button was pressed. */
    private static HttpResponse<String> decide(URI authorize, String choice) throws Exception {
        Map<String, String> form = new LinkedHashMap<>(query(authorize));
        form.put("choice", choice);
        String body = form.entrySet().stream()
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return BROWSER.send(HttpRequest.newBuilder(zoomUrl("/oauth/decision"))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void setZoomFault(String mode) throws Exception {
        HttpResponse<String> response = BROWSER.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + identityPort + "/dev/faults"))
                .POST(HttpRequest.BodyPublishers.ofString("{\"service\":\"zoom\",\"mode\":\"" + mode + "\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
    }

    private static Map<String, String> query(URI url) {
        return UriComponentsBuilder.fromUri(url).build().getQueryParams().toSingleValueMap().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> URLDecoder.decode(entry.getValue(), StandardCharsets.UTF_8), (a, b) -> a, LinkedHashMap::new));
    }

    private static String randomVerifier() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String challengeFor(String verifier) throws NoSuchAlgorithmException {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8)));
    }

    private static URI zoomUrl(String path) {
        return URI.create("http://127.0.0.1:" + zoomPort + path);
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static boolean nodeIsAvailable() {
        try {
            Process probe = new ProcessBuilder("node", "--version").redirectErrorStream(true).start();
            probe.getInputStream().readAllBytes();
            return probe.waitFor() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }
}
