package com.scrooge.crm.clientrequest.infrastructure.gmail;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxAuthorizationPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort;
import com.scrooge.crm.clientrequest.infrastructure.config.GmailProperties;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import com.scrooge.crm.clientrequest.infrastructure.config.MeetingsProperties;
import java.net.URI;
import java.time.Clock;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Google OAuth 2.0 authorization code with PKCE. Asks for offline access and forces the consent screen
 * so a refresh token is always issued. Nothing here logs a code, token, secret or response body.
 */
@Component
class GoogleOAuthAdapter implements MailboxAuthorizationPort {

    static final String READ_SCOPE = "https://www.googleapis.com/auth/gmail.readonly";
    static final String SEND_SCOPE = "https://www.googleapis.com/auth/gmail.send";
    private static final Set<String> SCOPES = Set.of(READ_SCOPE, SEND_SCOPE);
    private static final long DEFAULT_ACCESS_TOKEN_SECONDS = 300;

    private final RestClient http;
    private final GmailProperties properties;
    private final String calendarApiBaseUrl;
    private final Clock clock;

    GoogleOAuthAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, GmailProperties properties,
                       MeetingsProperties meetings, Clock clock) {
        this.http = http;
        this.properties = properties;
        this.calendarApiBaseUrl = meetings.calendarApiBaseUrl();
        this.clock = clock;
    }

    @Override
    public boolean isConfigured() {
        return properties.isConfigured();
    }

    @Override
    public Set<String> requiredScopes() {
        return SCOPES;
    }

    @Override
    public URI authorizationUrl(String state, String codeChallenge, Purpose purpose) {
        return UriComponentsBuilder.fromUriString(properties.authorizationUri())
            .queryParam("response_type", "code")
            .queryParam("client_id", properties.clientId())
            .queryParam("redirect_uri", callbackUrl(purpose))
            .queryParam("state", state)
            .queryParam("code_challenge", codeChallenge)
            .queryParam("code_challenge_method", "S256")
            .queryParam("scope", String.join(" ", scopesFor(purpose)))
            .queryParam("access_type", "offline")
            .queryParam("prompt", "consent")
            .build().encode().toUri();
    }

    @Override
    public URI landingUrl(boolean connected, Purpose purpose) {
        return URI.create(purpose == Purpose.CALENDAR ? properties.calendarLandingUrl(connected) : properties.landingUrl(connected));
    }

    @Override
    public Grant exchangeCode(String code, String codeVerifier, Purpose purpose) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("redirect_uri", callbackUrl(purpose));
        form.add("code_verifier", codeVerifier);
        TokenResponse response;
        try {
            response = token(form);
        } catch (RestClientResponseException e) {
            throw new MailboxException.Rejected("Google rejected the authorization code", e);
        } catch (RestClientException e) {
            throw new MailboxException.Unavailable("Google could not be reached", e);
        }
        if (response == null || blank(response.accessToken()) || blank(response.refreshToken())) {
            throw new MailboxException.Rejected("Google granted no offline access", null);
        }
        Set<String> granted = scopes(response.scope());
        if (!granted.containsAll(scopesFor(purpose))) {
            // The consent screen lets the agent untick individual permissions.
            throw new MailboxException.PermissionMissing();
        }
        String email = purpose == Purpose.CALENDAR ? calendarEmailAddress(response.accessToken()) : emailAddress(response.accessToken());
        return new Grant(response.refreshToken(), granted, email);
    }

    @Override
    public Access refresh(String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken);
        TokenResponse response;
        try {
            response = token(form);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 400 && "invalid_grant".equals(errorCode(e))) {
                throw new MailboxException.Revoked(e);
            }
            throw new MailboxException.Unavailable("Google refused to refresh access (" + e.getStatusCode().value() + ")", e);
        } catch (RestClientException e) {
            throw new MailboxException.Unavailable("Google could not be reached", e);
        }
        if (response == null || blank(response.accessToken())) {
            throw new MailboxException.Unavailable("Google returned no access token", null);
        }
        long lifetime = response.expiresIn() == null ? DEFAULT_ACCESS_TOKEN_SECONDS : response.expiresIn();
        String rotated = !blank(response.refreshToken()) && !response.refreshToken().equals(refreshToken) ? response.refreshToken() : null;
        return new Access(response.accessToken(), clock.instant().plusSeconds(lifetime), rotated);
    }

    @Override
    public void revoke(String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("token", refreshToken);
        http.post().uri(properties.revocationUri()).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
            .retrieve().toBodilessEntity();
    }

    private TokenResponse token(MultiValueMap<String, String> form) {
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        return http.post().uri(properties.tokenUri()).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
            .retrieve().body(TokenResponse.class);
    }

    /** The connected address, used as the From of replies. Best effort. */
    private String emailAddress(String accessToken) {
        try {
            Profile profile = http.get().uri(properties.apiBaseUrl() + "/gmail/v1/users/me/profile")
                .headers(h -> h.setBearerAuth(accessToken)).retrieve().body(Profile.class);
            return profile == null ? null : profile.emailAddress();
        } catch (RestClientException e) {
            return null;
        }
    }

    /**
     * The Google account behind a Calendar connection. The primary calendar is titled with the account's
     * address, and listing events is allowed by the one Calendar permission asked for, so no extra
     * permission is needed. Best effort.
     */
    private String calendarEmailAddress(String accessToken) {
        try {
            CalendarListing listing = http.get().uri(calendarApiBaseUrl + "/calendar/v3/calendars/primary/events?maxResults=1")
                .headers(h -> h.setBearerAuth(accessToken)).retrieve().body(CalendarListing.class);
            return listing == null || blank(listing.summary()) ? null : listing.summary();
        } catch (RestClientException e) {
            return null;
        }
    }

    private String callbackUrl(Purpose purpose) {
        return purpose == Purpose.CALENDAR ? properties.calendarCallbackUrl() : properties.callbackUrl();
    }

    private static List<String> scopesFor(Purpose purpose) {
        return purpose == Purpose.CALENDAR ? List.of(CalendarPort.SCOPE) : List.of(READ_SCOPE, SEND_SCOPE);
    }

    private static String errorCode(RestClientResponseException e) {
        try {
            ErrorBody body = e.getResponseBodyAs(ErrorBody.class);
            return body == null ? null : body.error();
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    private static Set<String> scopes(String scope) {
        return blank(scope) ? Set.of() : new LinkedHashSet<>(Arrays.asList(scope.strip().split("\\s+")));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TokenResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("refresh_token") String refreshToken,
        @JsonProperty("expires_in") Long expiresIn,
        String scope
    ) {

        @Override
        public String toString() {
            return "TokenResponse[<redacted>]";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ErrorBody(String error) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Profile(String emailAddress) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CalendarListing(String summary) {
    }
}
