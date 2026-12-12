package com.scrooge.crm.meetingcopilot.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The safety rules of the connect flow's configuration: the key that seals stored credentials is mandatory
 * and well-formed, a half-configured OAuth client refuses to start, plain http is for loopback only, and
 * nothing secret can print.
 */
class OAuthPropertiesTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final OAuthProperties.Provider GOOGLE = new OAuthProperties.Provider(
            "g-client", "g-very-secret", "https://accounts.test/authorize", "https://oauth.test/token", "https://oauth.test/revoke", null);
    private static final OAuthProperties.Provider ZOOM = new OAuthProperties.Provider(
            "z-client", "z-very-secret", "https://zoom.test/oauth/authorize", "https://zoom.test/oauth/token",
            "https://zoom.test/oauth/revoke", "https://api.zoom.test/v2/");

    private static OAuthProperties props(String key, String redirect, String frontend, OAuthProperties.Provider google) {
        return new OAuthProperties(redirect, frontend, key, null, google, null);
    }

    @Test
    void theEncryptionKeyIsMandatory() {
        for (String missing : new String[] {null, "", "  "}) {
            assertThatThrownBy(() -> props(missing, "https://copilot.test", "https://app.test", GOOGLE))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("credential-encryption-key must be set");
        }
    }

    @Test
    void theEncryptionKeyMustBeBase64OfExactly32Bytes() {
        assertThatThrownBy(() -> props("not base64 !!", null, null, null)).hasMessageContaining("must be base64");
        assertThatThrownBy(() -> props(Base64.getEncoder().encodeToString(new byte[16]), null, null, null))
                .hasMessageContaining("exactly 32 bytes");
        assertThatCode(() -> props(KEY, null, null, null)).doesNotThrowAnyException();
    }

    @Test
    void theKeyIdDefaultsToK1() {
        assertThat(props(KEY, null, null, null).credentialKeyId()).isEqualTo("k1");
        assertThat(new OAuthProperties(null, null, KEY, " k7 ", null, null).credentialKeyId()).isEqualTo("k7");
    }

    @Test
    void connectingNeedsBothSomewhereToComeBackToAndSomewhereToLandAndAClient() {
        assertThat(props(KEY, "https://copilot.test", "https://app.test", GOOGLE).connectionsEnabled()).isTrue();
        assertThat(props(KEY, "https://copilot.test", null, GOOGLE).connectionsEnabled()).isFalse();
        assertThat(props(KEY, null, "https://app.test", GOOGLE).connectionsEnabled()).isFalse();
        assertThat(props(KEY, "https://copilot.test", "https://app.test", null).google().isConfigured()).isFalse();
    }

    @Test
    void aHalfConfiguredOAuthClientRefusesToStart() {
        assertThatThrownBy(() -> new OAuthProperties.Provider("id", "", "https://a.test", "https://t.test", "https://r.test", null))
                .hasMessageContaining("both a client id and a client secret");
        assertThatThrownBy(() -> new OAuthProperties.Provider("", "secret", "https://a.test", "https://t.test", "https://r.test", null))
                .hasMessageContaining("both a client id and a client secret");
        assertThatThrownBy(() -> new OAuthProperties.Provider("id", "secret", "https://a.test", "", "https://r.test", null))
                .hasMessageContaining("authorization, token and revocation URIs");
        assertThat(new OAuthProperties.Provider(null, null, null, null, null, null).isConfigured()).isFalse();
    }

    @Test
    void aConfiguredZoomClientNeedsAnApiBaseUrlOrTheServiceRefusesToStart() {
        // DENY: connecting would work and every later read would fail, so this fails at startup instead.
        OAuthProperties.Provider noApi = new OAuthProperties.Provider(
                "z-client", "z-very-secret", "https://zoom.test/a", "https://zoom.test/t", "https://zoom.test/r", null);
        assertThatThrownBy(() -> new OAuthProperties(null, null, KEY, null, null, noApi))
                .hasMessageContaining("zoom.api-base-url must be set");
        // ALLOW: a complete Zoom client, and no Zoom client at all (it is then simply not connectable).
        assertThatCode(() -> new OAuthProperties(null, null, KEY, null, null, ZOOM)).doesNotThrowAnyException();
        assertThat(new OAuthProperties(null, null, KEY, null, null, null).zoom().isConfigured()).isFalse();
    }

    @Test
    void theZoomApiBaseFollowsTheHttpsUnlessLoopbackRuleAndLosesItsTrailingSlash() {
        assertThat(ZOOM.apiBaseUrl()).isEqualTo("https://api.zoom.test/v2");
        // ALLOW: the local stand-in.
        assertThat(new OAuthProperties.Provider("id", "secret", "http://127.0.0.1:9098/a", "http://127.0.0.1:9098/t",
                "http://127.0.0.1:9098/r", "http://127.0.0.1:9098/v2").apiBaseUrl()).isEqualTo("http://127.0.0.1:9098/v2");
        // DENY: the Bearer token would travel in clear.
        for (String bad : List.of("http://api.zoom.example/v2", "ftp://localhost/v2")) {
            assertThatThrownBy(() -> new OAuthProperties.Provider("id", "secret", "https://a.test", "https://t.test", "https://r.test", bad))
                    .as("api base " + bad).hasMessageContaining("api-base-url");
        }
    }

    @Test
    void zoomHasItsOwnCallbackPathAndGoogleKeepsTheOneRegisteredWithGoogle() {
        OAuthProperties properties = new OAuthProperties("https://copilot.test", "https://app.test", KEY, null, GOOGLE, ZOOM);

        assertThat(properties.callbackUrl("zoom")).isEqualTo("https://copilot.test/api/v1/connectors/zoom/callback");
        assertThat(properties.callbackUrl("google")).isEqualTo("https://copilot.test/api/v1/connectors/google/callback");
    }

    @Test
    void everyUrlFollowsTheHttpsUnlessLoopbackRule() {
        // ALLOW
        assertThatCode(() -> props(KEY, "http://localhost:5173", "http://127.0.0.1:5173", new OAuthProperties.Provider(
                "id", "secret", "http://127.0.0.1:9100/authorize", "http://127.0.0.1:9100/token", "http://127.0.0.1:9100/revoke", null)))
                .doesNotThrowAnyException();
        // DENY: a callback or token endpoint over plain http to anywhere else would expose codes and tokens.
        for (String bad : List.of("http://copilot.example", "http://localhost.evil.example", "ftp://localhost")) {
            assertThatThrownBy(() -> props(KEY, bad, "https://app.test", null)).as("redirect " + bad).hasMessageContaining("redirect-base-url");
            assertThatThrownBy(() -> props(KEY, "https://copilot.test", bad, null)).as("frontend " + bad).hasMessageContaining("frontend-base-url");
            assertThatThrownBy(() -> new OAuthProperties.Provider("id", "secret", bad, "https://t.test", "https://r.test", null))
                    .as("authorization " + bad).hasMessageContaining("endpoint URI");
        }
    }

    @Test
    void theCallbackUrlIsTheRedirectBasePlusTheFamilyPathWhateverTheTrailingSlash() {
        // The path registered with Google; it must not change when a connector is added or removed.
        assertThat(props(KEY, "https://copilot.test", "https://app.test", GOOGLE).callbackUrl("google"))
                .isEqualTo("https://copilot.test/api/v1/connectors/google/callback");
        assertThat(props(KEY, "https://copilot.test/", "https://app.test", GOOGLE).callbackUrl("google"))
                .isEqualTo("https://copilot.test/api/v1/connectors/google/callback");
    }

    @Test
    void nothingSecretCanBePrintedByAccident() {
        String printed = props(KEY, "https://copilot.test", "https://app.test", GOOGLE).toString() + GOOGLE + ZOOM;

        assertThat(printed).doesNotContain(KEY).doesNotContain("g-very-secret").doesNotContain("z-very-secret").contains("<redacted>");
    }
}
