package com.scrooge.crm.clientrequest.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code crm.client-request.gmail.*}: the Google OAuth client, where Google sends the agent back to,
 * where the agent lands afterwards, and the key that seals stored refresh tokens. Leave the client id
 * or the key empty to switch Gmail off; the rest of the service still works.
 */
@ConfigurationProperties("crm.client-request.gmail")
public record GmailProperties(
    String redirectBaseUrl,
    String frontendBaseUrl,
    String credentialEncryptionKey,
    String credentialKeyId,
    String clientId,
    String clientSecret,
    String authorizationUri,
    String tokenUri,
    String revocationUri,
    String apiBaseUrl
) {

    public GmailProperties {
        credentialKeyId = blank(credentialKeyId) ? "k1" : credentialKeyId.strip();
        authorizationUri = blank(authorizationUri) ? "https://accounts.google.com/o/oauth2/v2/auth" : authorizationUri;
        tokenUri = blank(tokenUri) ? "https://oauth2.googleapis.com/token" : tokenUri;
        revocationUri = blank(revocationUri) ? "https://oauth2.googleapis.com/revoke" : revocationUri;
        apiBaseUrl = blank(apiBaseUrl) ? "https://gmail.googleapis.com" : apiBaseUrl;
        if (blank(clientId) != blank(clientSecret)) {
            throw new IllegalStateException("crm.client-request.gmail needs both client-id and client-secret, or neither");
        }
    }

    public boolean isConfigured() {
        return !blank(clientId) && !blank(redirectBaseUrl) && !blank(frontendBaseUrl);
    }

    /** Register exactly this URL with Google as an authorised redirect URI. */
    public String callbackUrl() {
        return trimSlash(redirectBaseUrl) + "/api/v1/mailbox/callback";
    }

    /** Google Calendar is connected on its own, so it has its own redirect URI to register with Google. */
    public String calendarCallbackUrl() {
        return trimSlash(redirectBaseUrl) + "/api/v1/mailbox/meeting-sources/calendar/callback";
    }

    public String landingUrl(boolean connected) {
        return landingUrl("gmail", connected);
    }

    public String calendarLandingUrl(boolean connected) {
        return landingUrl("calendar", connected);
    }

    private String landingUrl(String source, boolean connected) {
        return trimSlash(frontendBaseUrl) + "/app/cases/inbox?" + source + "=" + (connected ? "connected" : "failed");
    }

    private static String trimSlash(String url) {
        String value = url.strip();
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    @Override
    public String toString() {
        return "GmailProperties[redirectBaseUrl=" + redirectBaseUrl + ", frontendBaseUrl=" + frontendBaseUrl
            + ", clientId=" + clientId + ", secrets=<redacted>]";
    }
}
