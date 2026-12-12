package com.scrooge.crm.meetingcopilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Completion;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Failure;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Handshake;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorException;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorLandingPort;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorView;
import com.scrooge.crm.meetingcopilot.infrastructure.security.SecurityConfig;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * The connector endpoints over MockMvc with the real filter chain, and the connection service behind them
 * MOCKED (its own behaviour is {@code ConnectorConnectionServiceTest}'s job). Every rule gets an allow and a
 * deny case: the one unauthenticated route must stay open, and nothing else may.
 */
@WebMvcTest(ConnectorController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {ConnectorConnectionService.class, ConnectorLandingPort.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class ConnectorControllerTest {

    private static final UUID AGENT_ID = UUID.fromString("a1111111-1111-4111-8111-111111111111");
    private static final URI PROVIDER_URL = URI.create("https://accounts.google.com/o/oauth2/v2/auth?state=one-time");

    private final MockMvcTester mvc;
    private final ConnectorConnectionService connections;
    private final ConnectorLandingPort landing;

    ConnectorControllerTest(MockMvcTester mvc, ConnectorConnectionService connections, ConnectorLandingPort landing) {
        this.mvc = mvc;
        this.connections = connections;
        this.landing = landing;
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor agent() {
        return jwt().jwt(token -> token.subject(AGENT_ID.toString()));
    }

    // --- status ------------------------------------------------------------------------------

    @Test
    void statusIsPerAgentAndShowsRealStateIncludingNeedsReconnect() {
        when(connections.status(AGENT_ID)).thenReturn(List.of(
                new ConnectorView(ConnectorProvider.GMAIL, ConnectorView.State.CONNECTED, "agent@example.test", Instant.parse("2026-10-05T01:00:00Z"), null),
                new ConnectorView(ConnectorProvider.GOOGLE_CALENDAR, ConnectorView.State.NEEDS_REAUTH, "agent@example.test", Instant.parse("2026-10-05T01:00:00Z"), null),
                new ConnectorView(ConnectorProvider.ZOOM, ConnectorView.State.CONNECTED, "maya.lim@scrooge.example", Instant.parse("2026-10-05T01:00:00Z"), null)));

        var result = mvc.get().uri("/api/v1/connectors").with(agent()).exchange(); // executed once; assertThat on a lazy request would re-run it

        assertThat(result).hasStatusOk().bodyJson().extractingPath("$.gmailEnabled").isEqualTo(true);
        assertThat(result).bodyJson().extractingPath("$.calendarEnabled").isEqualTo(false); // needs reconnecting is not "usable"
        assertThat(result).bodyJson().extractingPath("$.zoomEnabled").isEqualTo(true);
        assertThat(result).bodyJson().extractingPath("$.items[1].status").isEqualTo("NEEDS_REAUTH");
        assertThat(result).bodyJson().extractingPath("$.items[0].account").isEqualTo("agent@example.test");
        // Gmail, Calendar and Zoom are the only connectors; the page must never be offered a fourth.
        assertThat(result).bodyJson().extractingPath("$.items[*].id").asArray().containsExactly("gmail", "calendar", "zoom");
        verify(connections).status(AGENT_ID); // the calling Agent's own id - never a request parameter
    }

    @Test
    void aSourceTheDeploymentCannotConnectIsReportedNotConfigured() {
        when(connections.status(AGENT_ID)).thenReturn(List.of(
                new ConnectorView(ConnectorProvider.GMAIL, ConnectorView.State.NOT_CONFIGURED, null, null, null),
                new ConnectorView(ConnectorProvider.GOOGLE_CALENDAR, ConnectorView.State.NOT_CONNECTED, null, null, null)));

        var result = mvc.get().uri("/api/v1/connectors").with(agent()).exchange();

        assertThat(result).bodyJson().extractingPath("$.items[0].status").isEqualTo("NOT_CONFIGURED");
        assertThat(result).bodyJson().extractingPath("$.items[1].status").isEqualTo("NOT_CONNECTED");
    }

    @Test
    void statusWithoutATokenIsRejected() {
        assertThat(mvc.get().uri("/api/v1/connectors")).hasStatus(401);
    }

    // --- connect -----------------------------------------------------------------------------

    @Test
    void connectReturnsTheProviderUrlAndSetsAnHttpOnlyLaxBindingCookie() throws Exception {
        when(connections.begin(AGENT_ID, ConnectorProvider.GMAIL)).thenReturn(new Handshake(PROVIDER_URL, "binding-secret-value", Duration.ofMinutes(10)));

        var response = mvc.post().uri("/api/v1/connectors/gmail/connect").with(agent()).exchange().getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains(PROVIDER_URL.toString());
        String cookie = response.getHeader("Set-Cookie");
        assertThat(cookie).startsWith("copilot_oauth_binding=binding-secret-value")
                .contains("HttpOnly", "SameSite=Lax", "Path=/api/v1/connectors", "Max-Age=600");
        // The binding value is a cookie secret: it must not also ride in the body.
        assertThat(response.getContentAsString()).doesNotContain("binding-secret-value");
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
    }

    @Test
    void connectWithoutATokenIsRejectedAndStartsNothing() {
        assertThat(mvc.post().uri("/api/v1/connectors/gmail/connect")).hasStatus(401);
        verify(connections, never()).begin(any(), any());
    }

    @Test
    void connectingAnUnknownConnectorIs404() {
        assertThat(mvc.post().uri("/api/v1/connectors/dropbox/connect").with(agent())).hasStatus(404);
    }

    @Test
    void theRemovedGoogleDriveConnectorIsUnknownEverywhere() {
        assertThat(mvc.post().uri("/api/v1/connectors/drive/connect").with(agent())).as("drive connect").hasStatus(404);
        assertThat(mvc.post().uri("/api/v1/connectors/drive/disconnect").with(agent())).as("drive disconnect").hasStatus(404);
        // Its callback would be unauthenticated like Google's, so an old provider redirect must land on a plain 404, never a handshake.
        assertThat(mvc.get().uri("/api/v1/connectors/drive/callback?code=c&state=s")).hasStatus(404);
        verify(connections, never()).begin(any(), any());
        verify(connections, never()).complete(any(), any(), any(), any());
    }

    // --- zoom: its own connect, callback and disconnect --------------------------------------------

    @Test
    void zoomConnectsLikeGmailAndNeedsABearerTokenToStart() throws Exception {
        when(connections.begin(AGENT_ID, ConnectorProvider.ZOOM)).thenReturn(new Handshake(URI.create("https://zoom.us/oauth/authorize?state=one-time"), "binding-secret-value", Duration.ofMinutes(10)));

        var response = mvc.post().uri("/api/v1/connectors/zoom/connect").with(agent()).exchange().getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("https://zoom.us/oauth/authorize").doesNotContain("binding-secret-value");
        assertThat(response.getHeader("Set-Cookie")).startsWith("copilot_oauth_binding=binding-secret-value").contains("HttpOnly", "SameSite=Lax");
        // DENY: no token, nothing starts.
        assertThat(mvc.post().uri("/api/v1/connectors/zoom/connect")).hasStatus(401);
        verify(connections).begin(any(), any());
    }

    @Test
    void zoomsCallbackIsOpenLikeGooglesAndRedirectsWithoutCarryingTheCodeOrState() {
        when(connections.complete("the-state", "binding-secret-value", ConnectorProvider.Family.ZOOM, "the-code"))
                .thenReturn(new Completion(ConnectorProvider.ZOOM, Failure.NONE));
        when(landing.connected(ConnectorProvider.ZOOM)).thenReturn(URI.create("https://app.test/app/meetings/connectors?connected=zoom"));

        var response = mvc.get().uri("/api/v1/connectors/zoom/callback?code=the-code&state=the-state")
                .cookie(new Cookie("copilot_oauth_binding", "binding-secret-value")).exchange().getResponse();

        assertThat(response.getStatus()).isEqualTo(302);
        assertThat(response.getHeader("Location")).isEqualTo("https://app.test/app/meetings/connectors?connected=zoom")
                .doesNotContain("the-code").doesNotContain("the-state");
        assertThat(response.getHeader("Set-Cookie")).startsWith("copilot_oauth_binding=;").contains("Max-Age=0");
    }

    @Test
    void aFailedZoomCallbackSaysZoomAndNothingAboutWhichCheckFailed() {
        when(connections.complete(any(), any(), any(), any())).thenReturn(new Completion(null, Failure.REJECTED));
        when(landing.failed(ConnectorProvider.Family.ZOOM, Failure.REJECTED))
                .thenReturn(URI.create("https://app.test/app/meetings/connectors?connect_error=zoom"));

        var response = mvc.get().uri("/api/v1/connectors/zoom/callback?error=access_denied&state=s").exchange().getResponse();

        assertThat(response.getStatus()).isEqualTo(302);
        assertThat(response.getHeader("Location")).isEqualTo("https://app.test/app/meetings/connectors?connect_error=zoom");
        verify(connections).complete(eq("s"), any(), eq(ConnectorProvider.Family.ZOOM), eq(null)); // the Agent pressed Deny: no code
    }

    @Test
    void zoomCanBeDisconnectedByTheAgentWhoOwnsItAndNotWithoutAToken() {
        when(connections.disconnect(AGENT_ID, ConnectorProvider.ZOOM)).thenReturn(true);
        when(connections.status(AGENT_ID)).thenReturn(List.of(
                new ConnectorView(ConnectorProvider.ZOOM, ConnectorView.State.NOT_CONNECTED, null, null, null)));

        var result = mvc.post().uri("/api/v1/connectors/zoom/disconnect").with(agent()).exchange();

        assertThat(result).hasStatusOk().bodyJson().extractingPath("$.id").isEqualTo("zoom");
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("NOT_CONNECTED");
        assertThat(mvc.post().uri("/api/v1/connectors/zoom/disconnect")).hasStatus(401);
    }

    @Test
    void connectingWhereTheDeploymentHasNoOAuthClientIs501NotAFakeConnect() {
        when(connections.begin(AGENT_ID, ConnectorProvider.GMAIL)).thenThrow(new ConnectorException.NotConfiguredException(ConnectorProvider.GMAIL));

        assertThat(mvc.post().uri("/api/v1/connectors/gmail/connect").with(agent())).hasStatus(501);
    }

    // --- callback: the one unauthenticated route -------------------------------------------------

    @Test
    void theCallbackNeedsNoBearerTokenAndRedirectsOnSuccessWithoutCarryingTheCodeOrState() {
        when(connections.complete("the-state", "binding-secret-value", ConnectorProvider.Family.GOOGLE, "the-code"))
                .thenReturn(new Completion(ConnectorProvider.GMAIL, Failure.NONE));
        when(landing.connected(ConnectorProvider.GMAIL)).thenReturn(URI.create("https://app.test/app/meetings/connectors?connected=gmail"));

        var response = mvc.get().uri("/api/v1/connectors/google/callback?code=the-code&state=the-state")
                .cookie(new Cookie("copilot_oauth_binding", "binding-secret-value")).exchange().getResponse();

        assertThat(response.getStatus()).isEqualTo(302);
        assertThat(response.getHeader("Location")).isEqualTo("https://app.test/app/meetings/connectors?connected=gmail")
                .doesNotContain("the-code").doesNotContain("the-state");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        // The binding cookie is spent either way.
        assertThat(response.getHeader("Set-Cookie")).startsWith("copilot_oauth_binding=;").contains("Max-Age=0");
    }

    @Test
    void aFailedCallbackRedirectsToTheSamePageAndSaysNothingAboutWhichCheckFailed() {
        when(connections.complete(any(), any(), any(), any())).thenReturn(new Completion(null, Failure.REJECTED));
        when(landing.failed(ConnectorProvider.Family.GOOGLE, Failure.REJECTED)).thenReturn(URI.create("https://app.test/app/meetings/connectors?connect_error=google"));

        var response = mvc.get().uri("/api/v1/connectors/google/callback?code=c&state=replayed").exchange().getResponse();

        assertThat(response.getStatus()).isEqualTo(302);
        assertThat(response.getHeader("Location")).isEqualTo("https://app.test/app/meetings/connectors?connect_error=google");
    }

    @Test
    void aCallbackForAnUnknownProviderFamilyIs404AndCompletesNothing() {
        assertThat(mvc.get().uri("/api/v1/connectors/dropbox/callback?code=c&state=s")).hasStatus(404);
        verify(connections, never()).complete(any(), any(), any(), any());
    }

    @Test
    void onlyGetIsOpenOnTheCallbackPath() {
        assertThat(mvc.post().uri("/api/v1/connectors/google/callback?code=c&state=s")).hasStatus(401);
    }

    // --- disconnect --------------------------------------------------------------------------

    @Test
    void disconnectReportsTheNewStateAndWhetherTheProviderConfirmedRevocation() {
        when(connections.disconnect(AGENT_ID, ConnectorProvider.GMAIL)).thenReturn(false);
        when(connections.status(AGENT_ID)).thenReturn(List.of(
                new ConnectorView(ConnectorProvider.GMAIL, ConnectorView.State.NOT_CONNECTED, null, null, null)));

        var result = mvc.post().uri("/api/v1/connectors/gmail/disconnect").with(agent()).exchange();

        assertThat(result).hasStatusOk().bodyJson().extractingPath("$.connected").isEqualTo(false);
        assertThat(result).bodyJson().extractingPath("$.revocationConfirmed").isEqualTo(false);
        verify(connections).disconnect(eq(AGENT_ID), eq(ConnectorProvider.GMAIL));
    }

    @Test
    void disconnectWithoutATokenIsRejectedAndDisconnectsNothing() {
        assertThat(mvc.post().uri("/api/v1/connectors/gmail/disconnect")).hasStatus(401);
        verify(connections, never()).disconnect(any(), any());
    }
}
