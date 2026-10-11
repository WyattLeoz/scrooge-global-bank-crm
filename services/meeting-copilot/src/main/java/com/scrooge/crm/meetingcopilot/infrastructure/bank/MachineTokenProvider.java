package com.scrooge.crm.meetingcopilot.infrastructure.bank;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.infrastructure.config.TransactionProperties;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * The copilot's own service credential for the transaction service: an OAuth client-credentials token
 * (client_secret_basic), cached until shortly before it expires. Hand-rolled like {@code GoogleOAuth}
 * rather than adding the Spring OAuth2 client for one grant type.
 *
 * <p>Never logs the token, the secret or a response body.
 */
@Component
class MachineTokenProvider {

    private static final long EXPIRY_MARGIN_SECONDS = 30;

    private final RestClient restClient;
    private final TransactionProperties properties;
    private final Clock clock;

    private String cachedToken;
    private Instant cachedUntil = Instant.MIN;

    MachineTokenProvider(
            @Qualifier(TransactionRestClientConfig.TOKEN) RestClient restClient, TransactionProperties properties, Clock clock) {
        this.restClient = Objects.requireNonNull(restClient, "restClient");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    synchronized String accessToken() {
        Instant now = clock.instant();
        if (cachedToken != null && now.isBefore(cachedUntil)) {
            return cachedToken;
        }
        TokenResponse response;
        try {
            response = restClient.post()
                    .uri(properties.tokenUri())
                    .headers(headers -> headers.setBasicAuth(properties.clientId(), properties.clientSecret()))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body("grant_type=client_credentials&scope=" + URLEncoder.encode(properties.scope(), StandardCharsets.UTF_8))
                    .retrieve()
                    .body(TokenResponse.class);
        } catch (RestClientResponseException e) {
            // 400/401 from a token endpoint means our credential is wrong, which an Agent cannot fix.
            throw new SourceUnavailableException(Reason.PROVIDER_ERROR, "transaction token endpoint answered " + e.getStatusCode().value(), e);
        } catch (ResourceAccessException e) {
            throw new SourceUnavailableException(Reason.TIMED_OUT, "transaction token endpoint unreachable", e);
        } catch (RestClientException e) {
            throw new SourceUnavailableException(Reason.PROVIDER_ERROR, "transaction token endpoint failed", e);
        }
        if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
            throw new SourceUnavailableException(Reason.PROVIDER_ERROR, "transaction token endpoint returned no token");
        }
        long lifetime = response.expiresIn() == null ? 300 : response.expiresIn();
        cachedToken = response.accessToken();
        cachedUntil = now.plusSeconds(Math.max(0, lifetime - EXPIRY_MARGIN_SECONDS));
        return cachedToken;
    }

    /** Forget the cached token, e.g. after the service rejected it. */
    synchronized void invalidate() {
        cachedToken = null;
        cachedUntil = Instant.MIN;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TokenResponse(@JsonProperty("access_token") String accessToken, @JsonProperty("expires_in") Long expiresIn) {
    }
}
