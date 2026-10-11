package com.scrooge.crm.meetingcopilot.infrastructure.connector;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorAuthorizationPort;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorException;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.infrastructure.config.OAuthProperties;
import java.net.URI;
import java.time.Clock;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The real OAuth 2.0 authorization-code-with-PKCE client for Google (Gmail and Calendar). Endpoints and
 * client credentials come from {@link OAuthProperties}, so pointing a deployment at other endpoints (or a
 * test at a fake authorization server) is configuration.
 *
 * <p>Client id and secret go in the form body; offline access and a forced consent screen so a refresh token
 * is always issued; one read-only scope per connector, granted incrementally and never merged
 * ({@code include_granted_scopes=false}) so connectors can be revoked independently. If a provider ever hands
 * back a rotated refresh token it is returned to the caller to be stored.
 *
 * <p>Nothing here logs a code, token, secret or response body; exceptions carry fixed text and a status.
 */
@Component
class OAuthConnectorAuthorizationAdapter implements ConnectorAuthorizationPort {

    private static final Map<ConnectorProvider, String> GOOGLE_SCOPES = Map.of(
            ConnectorProvider.GMAIL, "https://www.googleapis.com/auth/gmail.readonly",
            ConnectorProvider.GOOGLE_CALENDAR, "https://www.googleapis.com/auth/calendar.readonly");

    private static final long DEFAULT_ACCESS_TOKEN_SECONDS = 300;

    private final RestClient restClient;
    private final OAuthProperties properties;
    private final Clock clock;

    OAuthConnectorAuthorizationAdapter(
            @Qualifier(ConnectorRestClientConfig.PROVIDER) RestClient restClient, OAuthProperties properties, Clock clock) {
        this.restClient = Objects.requireNonNull(restClient, "restClient");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Google is the only OAuth client left, so every connector uses it. */
    private OAuthProperties.Provider client(ConnectorProvider provider) {
        return properties.google();
    }

    @Override
    public boolean isConfigured(ConnectorProvider provider) {
        return properties.connectionsEnabled() && client(provider).isConfigured();
    }

    @Override
    public URI authorizationUrl(ConnectorProvider provider, String state, String codeChallenge) {
        OAuthProperties.Provider client = client(provider);
        UriComponentsBuilder url = UriComponentsBuilder.fromUriString(client.authorizationUri())
                .queryParam("response_type", "code")
                .queryParam("client_id", client.clientId())
                .queryParam("redirect_uri", properties.callbackUrl(provider.family().pathSegment()))
                .queryParam("state", state)
                .queryParam("code_challenge", codeChallenge)
                .queryParam("code_challenge_method", "S256")
                .queryParam("scope", GOOGLE_SCOPES.get(provider))
                .queryParam("access_type", "offline")
                .queryParam("prompt", "consent")
                .queryParam("include_granted_scopes", "false");
        return url.build().encode().toUri();
    }

    @Override
    public TokenGrant exchangeCode(ConnectorProvider provider, String code, String codeVerifier) {
        OAuthProperties.Provider client = client(provider);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("redirect_uri", properties.callbackUrl(provider.family().pathSegment()));
        form.add("code_verifier", codeVerifier);

        TokenResponse response;
        try {
            response = tokenRequest(provider, client.tokenUri(), form);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 400 || status == 401) {
                throw new ConnectorException.RejectedException("the provider rejected the authorization code", e);
            }
            throw ProviderCalls.unavailable(e);
        } catch (ResourceAccessException e) {
            throw new SourceUnavailableException(Reason.TIMED_OUT, "provider unreachable", e);
        } catch (RestClientException e) {
            throw new SourceUnavailableException(Reason.PROVIDER_ERROR, "provider response unreadable", e);
        }
        if (response == null || isBlank(response.accessToken())) {
            throw new ConnectorException.RejectedException("the provider returned no access token", null);
        }
        if (isBlank(response.refreshToken())) {
            // Without offline access nothing could be read later: refuse rather than store something useless.
            throw new ConnectorException.RejectedException("the provider granted no offline access", null);
        }
        Set<String> granted = scopes(response.scope());
        if (!granted.contains(GOOGLE_SCOPES.get(provider))) {
            // Google lets the Agent untick individual permissions on the consent screen.
            throw new ConnectorException.PermissionMissingException(provider);
        }
        return new TokenGrant(response.refreshToken(), granted, accountLabel(provider, response.accessToken()));
    }

    @Override
    public RefreshedAccess refresh(ConnectorProvider provider, String refreshToken) {
        OAuthProperties.Provider client = client(provider);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken);

        TokenResponse response;
        try {
            response = tokenRequest(provider, client.tokenUri(), form);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 400 && "invalid_grant".equals(errorCode(e))) {
                throw new ConnectorException.RevokedException(provider);
            }
            throw ProviderCalls.unavailable(e);
        } catch (ResourceAccessException e) {
            throw new SourceUnavailableException(Reason.TIMED_OUT, "provider unreachable", e);
        } catch (RestClientException e) {
            throw new SourceUnavailableException(Reason.PROVIDER_ERROR, "provider response unreadable", e);
        }
        if (response == null || isBlank(response.accessToken())) {
            throw new SourceUnavailableException(Reason.PROVIDER_ERROR, "the provider returned no access token");
        }
        long lifetime = response.expiresIn() == null ? DEFAULT_ACCESS_TOKEN_SECONDS : response.expiresIn();
        String rotated = !isBlank(response.refreshToken()) && !response.refreshToken().equals(refreshToken) ? response.refreshToken() : null;
        return new RefreshedAccess(response.accessToken(), clock.instant().plusSeconds(lifetime), rotated);
    }

    @Override
    public void revoke(ConnectorProvider provider, String refreshToken) {
        OAuthProperties.Provider client = client(provider);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("token", refreshToken);
        ProviderCalls.call(() -> {
            restClient.post().uri(client.revocationUri()).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().toBodilessEntity();
            return Boolean.TRUE;
        });
    }

    private TokenResponse tokenRequest(ConnectorProvider provider, String uri, MultiValueMap<String, String> form) {
        OAuthProperties.Provider client = client(provider);
        form.add("client_id", client.clientId());
        form.add("client_secret", client.clientSecret());
        return restClient.post().uri(uri).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form).retrieve().body(TokenResponse.class);
    }

    /** Best-effort "connected as" label; its absence is normal and never fails a connection. */
    private String accountLabel(ConnectorProvider provider, String accessToken) {
        try {
            return switch (provider) {
                case GMAIL -> get("https://gmail.googleapis.com/gmail/v1/users/me/profile", accessToken, GmailProfile.class).emailAddress();
                case GOOGLE_CALENDAR -> get("https://www.googleapis.com/calendar/v3/calendars/primary?fields=id", accessToken, CalendarMeta.class).id();
            };
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private <T> T get(String uri, String accessToken, Class<T> type) {
        return restClient.get().uri(uri).headers(headers -> headers.setBearerAuth(accessToken)).retrieve().body(type);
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
        return scope == null || scope.isBlank()
                ? Set.of() : new LinkedHashSet<>(Arrays.asList(scope.trim().split("\\s+")));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TokenResponse(
            @JsonProperty("access_token") String accessToken, @JsonProperty("refresh_token") String refreshToken,
            @JsonProperty("expires_in") Long expiresIn, String scope) {

        @Override
        public String toString() {
            return "TokenResponse[<redacted>]";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ErrorBody(String error) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record GmailProfile(String emailAddress) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CalendarMeta(String id) {
    }
}
