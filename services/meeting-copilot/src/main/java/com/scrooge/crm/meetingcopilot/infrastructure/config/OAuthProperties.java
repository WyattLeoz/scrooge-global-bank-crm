package com.scrooge.crm.meetingcopilot.infrastructure.config;

import java.util.Base64;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Everything the per-user connect flow needs from its environment ({@code crm.copilot.oauth.*}): the
 * key that seals stored credentials, where the provider should send the Agent back to, where the Agent
 * lands afterwards, and the two OAuth clients (Google for Gmail and Calendar, Zoom for recordings). All of it
 * is environment-supplied, so moving from a laptop to AWS changes values (redirect base URL, secrets from a
 * secrets manager), not code.
 *
 * <p>Nothing here is a secret except the encryption key and the client secrets, and none of them
 * can reach a log: every record that holds one overrides {@code toString}.
 */
@ConfigurationProperties("crm.copilot.oauth")
public record OAuthProperties(
        String redirectBaseUrl, String frontendBaseUrl, String credentialEncryptionKey, String credentialKeyId,
        Provider google, Provider zoom) {

    private static final String DEFAULT_KEY_ID = "k1";

    public OAuthProperties {
        if (credentialEncryptionKey == null || credentialEncryptionKey.isBlank()) {
            throw new IllegalStateException("crm.copilot.oauth.credential-encryption-key must be set (a base64 32-byte key)");
        }
        try {
            if (Base64.getDecoder().decode(credentialEncryptionKey.trim()).length != 32) {
                throw new IllegalStateException("crm.copilot.oauth.credential-encryption-key must decode to exactly 32 bytes");
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("crm.copilot.oauth.credential-encryption-key must be base64");
        }
        credentialKeyId = credentialKeyId == null || credentialKeyId.isBlank() ? DEFAULT_KEY_ID : credentialKeyId.trim();
        if (notBlank(redirectBaseUrl)) {
            UrlPolicy.requireHttpsUnlessLoopback(redirectBaseUrl, "crm.copilot.oauth.redirect-base-url");
        }
        if (notBlank(frontendBaseUrl)) {
            UrlPolicy.requireHttpsUnlessLoopback(frontendBaseUrl, "crm.copilot.oauth.frontend-base-url");
        }
        google = google == null ? Provider.UNSET : google;
        zoom = zoom == null ? Provider.UNSET : zoom;
        // The recordings API is a different host from the OAuth endpoints, and a configured Zoom client with
        // nowhere to read from would connect and then fail on every turn: refuse to start instead.
        if (zoom.isConfigured() && !notBlank(zoom.apiBaseUrl())) {
            throw new IllegalStateException("crm.copilot.oauth.zoom.api-base-url must be set when the Zoom client is configured");
        }
    }

    /** Connecting needs somewhere for the provider to send the Agent back to and somewhere to send them on to. */
    public boolean connectionsEnabled() {
        return notBlank(redirectBaseUrl) && notBlank(frontendBaseUrl);
    }

    /** The URL to register with the provider: {@code <redirect-base-url>/api/v1/connectors/<family>/callback}. */
    public String callbackUrl(String familyPathSegment) {
        String base = redirectBaseUrl.trim();
        return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + "/api/v1/connectors/" + familyPathSegment + "/callback";
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * One OAuth client: its credentials and the three endpoints the connect flow calls. {@code apiBaseUrl} is where
     * the provider's own API lives when the connector needs it beyond the OAuth endpoints (Zoom, whose
     * {@code /users/me} and recordings are under it); Google's are fixed in the adapters, so it is null there.
     */
    public record Provider(
            String clientId, String clientSecret, String authorizationUri, String tokenUri, String revocationUri,
            String apiBaseUrl) {

        static final Provider UNSET = new Provider(null, null, null, null, null, null);

        public Provider {
            boolean anyCredential = notBlank(clientId) || notBlank(clientSecret);
            if (anyCredential && !(notBlank(clientId) && notBlank(clientSecret))) {
                throw new IllegalStateException("an OAuth client needs both a client id and a client secret (or neither, to switch it off)");
            }
            if (anyCredential && !(notBlank(authorizationUri) && notBlank(tokenUri) && notBlank(revocationUri))) {
                throw new IllegalStateException("an OAuth client needs its authorization, token and revocation URIs");
            }
            for (String uri : new String[] {authorizationUri, tokenUri, revocationUri}) {
                if (notBlank(uri)) {
                    UrlPolicy.requireHttpsUnlessLoopback(uri, "crm.copilot.oauth.<provider> endpoint URI");
                }
            }
            if (notBlank(apiBaseUrl)) {
                UrlPolicy.requireHttpsUnlessLoopback(apiBaseUrl, "crm.copilot.oauth.<provider>.api-base-url");
                apiBaseUrl = apiBaseUrl.trim().replaceAll("/+$", ""); // callers append "/users/me", not "//users/me"
            }
        }

        public boolean isConfigured() {
            return notBlank(clientId) && notBlank(clientSecret);
        }

        @Override
        public String toString() {
            return "Provider[clientId=" + clientId + ", clientSecret=<redacted>, authorizationUri=" + authorizationUri + "]";
        }
    }

    @Override
    public String toString() {
        return "OAuthProperties[redirectBaseUrl=" + redirectBaseUrl + ", frontendBaseUrl=" + frontendBaseUrl
                + ", credentialEncryptionKey=<redacted>, credentialKeyId=" + credentialKeyId + "]";
    }
}
