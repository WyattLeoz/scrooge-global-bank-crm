package com.scrooge.crm.meetingcopilot.infrastructure.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorAuthorizationPort.RefreshedAccess;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorAuthorizationPort.TokenGrant;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorException;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.infrastructure.config.OAuthProperties;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The real OAuth client against a MOCKED Google authorization server and API (the real ones are never
 * called in the suite - so this proves what we SEND and how every answer is read, not that Google
 * accepts it; that is the manual consent step, reported separately as unverified until done).
 */
class OAuthConnectorAuthorizationAdapterTest {

    private static final Instant NOW = Instant.parse("2026-10-05T01:00:00Z");
    private static final String GMAIL_SCOPE = "https://www.googleapis.com/auth/gmail.readonly";
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    private static final String ZOOM_BASIC = "Basic " + Base64.getEncoder()
            .encodeToString("z-client:test-zoom-client-secret".getBytes(StandardCharsets.UTF_8));
    private static final String ZOOM_CALLBACK = "https://copilot.test/api/v1/connectors/zoom/callback";
    private static final String ZOOM_SCOPES =
            "cloud_recording:read:list_user_recordings meeting:read:list_past_participants user:read:user";

    private final OAuthProperties properties = new OAuthProperties("https://copilot.test", "https://app.test", KEY, "k1",
            new OAuthProperties.Provider("g-client", "g-secret", "https://accounts.test/authorize", "https://oauth.test/token", "https://oauth.test/revoke", null),
            new OAuthProperties.Provider("z-client", "test-zoom-client-secret", "https://zoom.test/oauth/authorize",
                    "https://zoom.test/oauth/token", "https://zoom.test/oauth/revoke", "https://api.zoom.test/v2"));

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final OAuthConnectorAuthorizationAdapter adapter =
            new OAuthConnectorAuthorizationAdapter(builder.build(), properties, Clock.fixed(NOW, ZoneOffset.UTC));

    private static Map<String, String> query(URI url) {
        return UriComponentsBuilder.fromUri(url).build().getQueryParams().toSingleValueMap().entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey,
                        e -> java.net.URLDecoder.decode(e.getValue(), StandardCharsets.UTF_8)));
    }

    // --- authorization URLs --------------------------------------------------------------------------

    @Test
    void aGoogleAuthorizationUrlCarriesPkceOfflineAccessAndExactlyOneScopeAndNoSecret() {
        URI url = adapter.authorizationUrl(ConnectorProvider.GMAIL, "the-state", "the-challenge");

        assertThat(url.toString()).startsWith("https://accounts.test/authorize?").doesNotContain("g-secret");
        assertThat(query(url)).containsEntry("response_type", "code").containsEntry("client_id", "g-client")
                .containsEntry("redirect_uri", "https://copilot.test/api/v1/connectors/google/callback")
                .containsEntry("state", "the-state").containsEntry("code_challenge", "the-challenge")
                .containsEntry("code_challenge_method", "S256").containsEntry("scope", GMAIL_SCOPE)
                .containsEntry("access_type", "offline").containsEntry("prompt", "consent")
                // Never merged with the Agent's other grants: connectors must be revocable independently.
                .containsEntry("include_granted_scopes", "false");
    }

    @Test
    void eachGoogleConnectorAsksForOnlyItsOwnPermission() {
        assertThat(query(adapter.authorizationUrl(ConnectorProvider.GOOGLE_CALENDAR, "s", "c")).get("scope"))
                .isEqualTo("https://www.googleapis.com/auth/calendar.readonly");
    }

    @Test
    void theOnlyGooglePermissionsEverAskedForAreReadOnlyGmailAndReadOnlyCalendar() {
        // The Google Cloud "Data access" list is exactly these two; a third scope appearing here would need a new consent.
        for (ConnectorProvider provider : ConnectorProvider.values()) {
            if (provider.family() == ConnectorProvider.Family.GOOGLE) {
                assertThat(query(adapter.authorizationUrl(provider, "s", "c")).get("scope"))
                        .isIn(GMAIL_SCOPE, "https://www.googleapis.com/auth/calendar.readonly");
            }
        }
        assertThat(ConnectorProvider.values())
                .containsExactly(ConnectorProvider.GMAIL, ConnectorProvider.GOOGLE_CALENDAR, ConnectorProvider.ZOOM);
    }

    @Test
    void aProviderIsConfiguredOnlyWhenTheDeploymentHasBothItsClientAndSomewhereToComeBackTo() {
        assertThat(adapter.isConfigured(ConnectorProvider.GMAIL)).isTrue();
        assertThat(adapter.isConfigured(ConnectorProvider.ZOOM)).isTrue();
        OAuthProperties noRedirect = new OAuthProperties(null, null, KEY, "k1", properties.google(), properties.zoom());
        assertThat(new OAuthConnectorAuthorizationAdapter(builder.build(), noRedirect, Clock.fixed(NOW, ZoneOffset.UTC))
                .isConfigured(ConnectorProvider.GMAIL)).isFalse();
        OAuthProperties noClient = new OAuthProperties("https://copilot.test", "https://app.test", KEY, "k1", null, null);
        assertThat(new OAuthConnectorAuthorizationAdapter(builder.build(), noClient, Clock.fixed(NOW, ZoneOffset.UTC))
                .isConfigured(ConnectorProvider.GMAIL)).isFalse();
    }

    @Test
    void zoomAndGoogleAreConfiguredIndependentlyOfEachOther() {
        OAuthProperties onlyGoogle = new OAuthProperties("https://copilot.test", "https://app.test", KEY, "k1", properties.google(), null);
        OAuthConnectorAuthorizationAdapter googleOnly =
                new OAuthConnectorAuthorizationAdapter(builder.build(), onlyGoogle, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(googleOnly.isConfigured(ConnectorProvider.GMAIL)).isTrue();
        assertThat(googleOnly.isConfigured(ConnectorProvider.ZOOM)).isFalse();

        OAuthProperties onlyZoom = new OAuthProperties("https://copilot.test", "https://app.test", KEY, "k1", null, properties.zoom());
        OAuthConnectorAuthorizationAdapter zoomOnly =
                new OAuthConnectorAuthorizationAdapter(builder.build(), onlyZoom, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(zoomOnly.isConfigured(ConnectorProvider.ZOOM)).isTrue();
        assertThat(zoomOnly.isConfigured(ConnectorProvider.GMAIL)).isFalse();
    }

    // --- Zoom: authorization URL -------------------------------------------------------------------------

    @Test
    void aZoomAuthorizationUrlCarriesPkceAndNoneOfGooglesExtrasNorAScopeNorTheSecret() {
        URI url = adapter.authorizationUrl(ConnectorProvider.ZOOM, "the-state", "the-challenge");

        assertThat(url.toString()).startsWith("https://zoom.test/oauth/authorize?").doesNotContain("test-zoom-client-secret");
        assertThat(query(url)).containsEntry("response_type", "code").containsEntry("client_id", "z-client")
                .containsEntry("redirect_uri", ZOOM_CALLBACK).containsEntry("state", "the-state")
                .containsEntry("code_challenge", "the-challenge").containsEntry("code_challenge_method", "S256")
                // Zoom takes its scopes from the app's configuration, and none of Google's parameters mean anything to it.
                .doesNotContainKeys("scope", "access_type", "prompt", "include_granted_scopes");
    }

    // --- Zoom: code exchange ---------------------------------------------------------------------------

    @Test
    void exchangingAZoomCodeAuthenticatesTheClientWithBasicNotTheFormAndReturnsTheGrant() {
        server.expect(requestTo("https://zoom.test/oauth/token")).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", ZOOM_BASIC))
                .andExpect(content().formDataContains(Map.of(
                        "grant_type", "authorization_code", "code", "the-code", "code_verifier", "the-verifier",
                        "redirect_uri", ZOOM_CALLBACK)))
                .andExpect(content().string(not(containsString("client_secret"))))
                .andExpect(content().string(not(containsString("client_id"))))
                .andRespond(withSuccess("{\"access_token\":\"test-zoom-access-token\",\"token_type\":\"bearer\","
                        + "\"refresh_token\":\"test-zoom-refresh-token\",\"expires_in\":3599,\"scope\":\"" + ZOOM_SCOPES + "\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.zoom.test/v2/users/me")).andExpect(header("Authorization", "Bearer test-zoom-access-token"))
                .andRespond(withSuccess("{\"id\":\"zoom-user\",\"email\":\"maya.lim@scrooge.example\"}", MediaType.APPLICATION_JSON));

        TokenGrant grant = adapter.exchangeCode(ConnectorProvider.ZOOM, "the-code", "the-verifier");

        assertThat(grant.refreshToken()).isEqualTo("test-zoom-refresh-token");
        assertThat(grant.grantedScopes()).containsExactlyInAnyOrder(ZOOM_SCOPES.split(" "));
        assertThat(grant.accountLabel()).isEqualTo("maya.lim@scrooge.example");
        server.verify();
    }

    @Test
    void aZoomGrantMissingAnyOneOfTheThreeRequiredScopesIsToldSo() {
        for (String missing : ZOOM_SCOPES.split(" ")) {
            String granted = String.join(" ", java.util.Arrays.stream(ZOOM_SCOPES.split(" ")).filter(scope -> !scope.equals(missing)).toList());
            server.reset();
            server.expect(requestTo("https://zoom.test/oauth/token")).andRespond(withSuccess(
                    "{\"access_token\":\"test-zoom-access-token\",\"refresh_token\":\"test-zoom-refresh-token\",\"scope\":\"" + granted + "\"}",
                    MediaType.APPLICATION_JSON));

            assertThatThrownBy(() -> adapter.exchangeCode(ConnectorProvider.ZOOM, "c", "v")).as("without " + missing)
                    .isInstanceOf(ConnectorException.PermissionMissingException.class);
        }
    }

    @Test
    void aFailedZoomAccountLabelLookupNeverFailsTheConnection() {
        server.expect(requestTo("https://zoom.test/oauth/token")).andRespond(withSuccess(
                "{\"access_token\":\"test-zoom-access-token\",\"refresh_token\":\"test-zoom-refresh-token\",\"scope\":\"" + ZOOM_SCOPES + "\"}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.zoom.test/v2/users/me")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        TokenGrant grant = adapter.exchangeCode(ConnectorProvider.ZOOM, "c", "v");

        assertThat(grant.refreshToken()).isEqualTo("test-zoom-refresh-token");
        assertThat(grant.accountLabel()).isNull();
    }

    @Test
    void aZoomCodeTheProviderRejectsIsRejectedWithoutEchoingTheCode() {
        server.expect(requestTo("https://zoom.test/oauth/token")).andRespond(withStatus(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON).body("{\"reason\":\"Invalid authorization code the-secret-code\",\"error\":\"invalid_grant\"}"));

        assertThatThrownBy(() -> adapter.exchangeCode(ConnectorProvider.ZOOM, "the-secret-code", "v"))
                .isInstanceOf(ConnectorException.RejectedException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("the-secret-code").doesNotContain("invalid_grant"));
    }

    // --- code exchange ---------------------------------------------------------------------------------

    @Test
    void exchangingAGoogleCodeSendsPkceAndTheClientCredentialsInTheBodyAndReturnsTheGrant() {
        server.expect(requestTo("https://oauth.test/token")).andExpect(method(HttpMethod.POST))
                .andExpect(content().formDataContains(Map.of(
                        "grant_type", "authorization_code", "code", "the-code", "code_verifier", "the-verifier",
                        "redirect_uri", "https://copilot.test/api/v1/connectors/google/callback",
                        "client_id", "g-client", "client_secret", "g-secret")))
                .andRespond(withSuccess("{\"access_token\":\"acc\",\"refresh_token\":\"ref\",\"expires_in\":3599,\"scope\":\""
                        + GMAIL_SCOPE + " openid\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://gmail.googleapis.com/gmail/v1/users/me/profile")).andExpect(header("Authorization", "Bearer acc"))
                .andRespond(withSuccess("{\"emailAddress\":\"agent@example.test\"}", MediaType.APPLICATION_JSON));

        TokenGrant grant = adapter.exchangeCode(ConnectorProvider.GMAIL, "the-code", "the-verifier");

        assertThat(grant.refreshToken()).isEqualTo("ref");
        assertThat(grant.grantedScopes()).contains(GMAIL_SCOPE);
        assertThat(grant.accountLabel()).isEqualTo("agent@example.test");
        server.verify();
    }

    @Test
    void anAgentWhoUntickedThePermissionOnGoogleConsentScreenIsToldSo() {
        server.expect(requestTo("https://oauth.test/token"))
                .andRespond(withSuccess("{\"access_token\":\"acc\",\"refresh_token\":\"ref\",\"scope\":\"openid\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.exchangeCode(ConnectorProvider.GMAIL, "c", "v"))
                .isInstanceOf(ConnectorException.PermissionMissingException.class);
    }

    @Test
    void aResponseWithoutAnOfflineRefreshTokenIsRefusedBecauseNothingCouldBeReadLater() {
        server.expect(requestTo("https://oauth.test/token"))
                .andRespond(withSuccess("{\"access_token\":\"acc\",\"scope\":\"" + GMAIL_SCOPE + "\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.exchangeCode(ConnectorProvider.GMAIL, "c", "v"))
                .isInstanceOf(ConnectorException.RejectedException.class).hasMessageContaining("no offline access");
    }

    @Test
    void aCodeTheProviderRejectsIsRejectedWithoutEchoingTheCodeOrTheBody() {
        server.expect(requestTo("https://oauth.test/token"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"invalid_grant\",\"detail\":\"code the-secret-code\"}"));

        assertThatThrownBy(() -> adapter.exchangeCode(ConnectorProvider.GMAIL, "the-secret-code", "v"))
                .isInstanceOf(ConnectorException.RejectedException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("the-secret-code").doesNotContain("invalid_grant"));
    }

    @Test
    void aProviderOutageDuringExchangeIsAnUnavailableSourceNotARejection() {
        server.expect(requestTo("https://oauth.test/token")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> adapter.exchangeCode(ConnectorProvider.GMAIL, "c", "v"))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PROVIDER_ERROR));
    }

    @Test
    void aFailedAccountLabelLookupNeverFailsTheConnection() {
        server.expect(requestTo("https://oauth.test/token")).andRespond(withSuccess(
                "{\"access_token\":\"acc\",\"refresh_token\":\"ref\",\"scope\":\"" + GMAIL_SCOPE + "\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://gmail.googleapis.com/gmail/v1/users/me/profile")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        TokenGrant grant = adapter.exchangeCode(ConnectorProvider.GMAIL, "c", "v");

        assertThat(grant.refreshToken()).isEqualTo("ref");
        assertThat(grant.accountLabel()).isNull();
    }

    @Test
    void aCalendarGrantIsLabelledWithTheCalendarsOwnId() {
        String calendarScope = "https://www.googleapis.com/auth/calendar.readonly";
        server.expect(requestTo("https://oauth.test/token")).andExpect(content().string(containsString("client_secret=g-secret")))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess("{\"access_token\":\"acc\",\"refresh_token\":\"ref\",\"scope\":\"" + calendarScope + "\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://www.googleapis.com/calendar/v3/calendars/primary?fields=id")).andExpect(header("Authorization", "Bearer acc"))
                .andRespond(withSuccess("{\"id\":\"agent@example.test\"}", MediaType.APPLICATION_JSON));

        TokenGrant grant = adapter.exchangeCode(ConnectorProvider.GOOGLE_CALENDAR, "c", "v");

        assertThat(grant.accountLabel()).isEqualTo("agent@example.test");
        server.verify();
    }

    // --- refresh -------------------------------------------------------------------------------------

    @Test
    void refreshingMintsAnAccessTokenThatExpiresWhenTheProviderSaysAndReportsNoRotationForGoogle() {
        server.expect(requestTo("https://oauth.test/token")).andExpect(content().formDataContains(Map.of("grant_type", "refresh_token", "refresh_token", "ref")))
                .andRespond(withSuccess("{\"access_token\":\"acc2\",\"expires_in\":3599}", MediaType.APPLICATION_JSON));

        RefreshedAccess access = adapter.refresh(ConnectorProvider.GMAIL, "ref");

        assertThat(access.accessToken()).isEqualTo("acc2");
        assertThat(access.expiresAt()).isEqualTo(NOW.plusSeconds(3599));
        assertThat(access.rotatedRefreshToken()).isNull();
    }

    @Test
    void aRotatedRefreshTokenIsHandedBackToBeStoredWheneverTheProviderSendsOne() {
        // Google normally keeps the token; if it ever rotates, the old one stops working, so the new one must be returned.
        server.expect(requestTo("https://oauth.test/token"))
                .andRespond(withSuccess("{\"access_token\":\"acc2\",\"refresh_token\":\"ref-2\",\"expires_in\":3599}", MediaType.APPLICATION_JSON));

        assertThat(adapter.refresh(ConnectorProvider.GMAIL, "ref-1").rotatedRefreshToken()).isEqualTo("ref-2");
    }

    @Test
    void invalidGrantMeansTheSavedPermissionWasRevokedNotThatTheProviderIsDown() {
        server.expect(requestTo("https://oauth.test/token"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"invalid_grant\"}"));

        assertThatThrownBy(() -> adapter.refresh(ConnectorProvider.GMAIL, "ref")).isInstanceOf(ConnectorException.RevokedException.class);
    }

    @Test
    void outagesAndRateLimitsAreNeverMistakenForARevocation() {
        server.expect(requestTo("https://oauth.test/token")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> adapter.refresh(ConnectorProvider.GMAIL, "ref"))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PROVIDER_ERROR));

        server.reset();
        server.expect(requestTo("https://oauth.test/token")).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        assertThatThrownBy(() -> adapter.refresh(ConnectorProvider.GMAIL, "ref"))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.RATE_LIMITED));

        server.reset();
        server.expect(requestTo("https://oauth.test/token")).andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"invalid_client\"}"));
        assertThatThrownBy(() -> adapter.refresh(ConnectorProvider.GMAIL, "ref")).isNotInstanceOf(ConnectorException.RevokedException.class);
    }

    // --- Zoom: refresh -----------------------------------------------------------------------------------

    @Test
    void refreshingAZoomTokenUsesBasicAuthAndHandsBackTheRotatedRefreshTokenBecauseTheOldOneIsDead() {
        server.expect(requestTo("https://zoom.test/oauth/token")).andExpect(header("Authorization", ZOOM_BASIC))
                .andExpect(content().formDataContains(Map.of("grant_type", "refresh_token", "refresh_token", "test-zoom-refresh-token-1")))
                .andExpect(content().string(not(containsString("client_secret"))))
                .andRespond(withSuccess("{\"access_token\":\"test-zoom-access-token-2\",\"token_type\":\"bearer\","
                        + "\"refresh_token\":\"test-zoom-refresh-token-2\",\"expires_in\":3599}", MediaType.APPLICATION_JSON));

        RefreshedAccess access = adapter.refresh(ConnectorProvider.ZOOM, "test-zoom-refresh-token-1");

        assertThat(access.accessToken()).isEqualTo("test-zoom-access-token-2");
        assertThat(access.expiresAt()).isEqualTo(NOW.plusSeconds(3599));
        assertThat(access.rotatedRefreshToken()).isEqualTo("test-zoom-refresh-token-2");
        server.verify();
    }

    @Test
    void zoomsInvalidTokenAnswerMeansRevokedAndAnOutageDoesNot() {
        // Zoom's real answer for a dead refresh token: 400 {"reason":"Invalid Token!","error":"invalid_grant"}.
        server.expect(requestTo("https://zoom.test/oauth/token")).andRespond(withStatus(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON).body("{\"reason\":\"Invalid Token!\",\"error\":\"invalid_grant\"}"));
        assertThatThrownBy(() -> adapter.refresh(ConnectorProvider.ZOOM, "test-zoom-refresh-token")).isInstanceOf(ConnectorException.RevokedException.class);

        server.reset();
        server.expect(requestTo("https://zoom.test/oauth/token")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> adapter.refresh(ConnectorProvider.ZOOM, "test-zoom-refresh-token"))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PROVIDER_ERROR));

        server.reset();
        server.expect(requestTo("https://zoom.test/oauth/token")).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON).body("{\"reason\":\"Invalid client_id or client_secret\",\"error\":\"invalid_client\"}"));
        assertThatThrownBy(() -> adapter.refresh(ConnectorProvider.ZOOM, "test-zoom-refresh-token"))
                .isNotInstanceOf(ConnectorException.RevokedException.class);
    }

    // --- revoke --------------------------------------------------------------------------------------

    @Test
    void disconnectingZoomPostsTheTokenWithBasicAuthAndFailureIsReported() {
        server.expect(requestTo("https://zoom.test/oauth/revoke")).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", ZOOM_BASIC))
                .andExpect(content().formDataContains(Map.of("token", "test-zoom-refresh-token")))
                .andExpect(content().string(not(containsString("client_secret"))))
                .andRespond(withSuccess("{\"status\":\"success\"}", MediaType.APPLICATION_JSON));
        adapter.revoke(ConnectorProvider.ZOOM, "test-zoom-refresh-token");
        server.verify();

        server.reset();
        server.expect(requestTo("https://zoom.test/oauth/revoke")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> adapter.revoke(ConnectorProvider.ZOOM, "test-zoom-refresh-token")).isInstanceOf(SourceUnavailableException.class);
    }

    @Test
    void disconnectingAsksTheProviderToRevokeTheTokenAndFailureIsReported() {
        server.expect(requestTo("https://oauth.test/revoke")).andExpect(content().formDataContains(Map.of("token", "ref")))
                .andRespond(withSuccess());
        adapter.revoke(ConnectorProvider.GMAIL, "ref");
        server.verify();

        server.reset();
        server.expect(requestTo("https://oauth.test/revoke")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> adapter.revoke(ConnectorProvider.GMAIL, "ref")).isInstanceOf(SourceUnavailableException.class);
    }
}
