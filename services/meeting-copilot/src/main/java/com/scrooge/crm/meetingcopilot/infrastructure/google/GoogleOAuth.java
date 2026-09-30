package com.scrooge.crm.meetingcopilot.infrastructure.google;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * Shared refresh-token grant exchange for Google APIs - both
 * {@link GoogleCalendarExternalContextAdapter} and
 * {@link GoogleGmailExternalContextAdapter} need the identical token call;
 * this is that logic pulled out once two callers needed it.
 */
final class GoogleOAuth {

    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";

    private GoogleOAuth() {
    }

    static String fetchAccessToken(RestClient restClient, String clientId, String clientSecret, String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("refresh_token", refreshToken);
        form.add("grant_type", "refresh_token");

        TokenResponse response = restClient.post()
                .uri(TOKEN_URL)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(TokenResponse.class);

        if (response == null || response.accessToken() == null) {
            throw new IllegalStateException("Google token exchange returned no access token");
        }
        return response.accessToken();
    }

    private record TokenResponse(@JsonProperty("access_token") String accessToken) {
    }
}
