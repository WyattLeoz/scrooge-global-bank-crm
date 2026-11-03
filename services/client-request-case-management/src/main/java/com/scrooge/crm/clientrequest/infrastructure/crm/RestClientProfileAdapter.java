package com.scrooge.crm.clientrequest.infrastructure.crm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.clientrequest.domain.context.ClientProfilePort;
import com.scrooge.crm.clientrequest.domain.context.ProfileChanges;
import com.scrooge.crm.clientrequest.domain.context.ProfileUpdateException;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Changes a client's profile in Client Management as the signed-in agent. Its update replaces the whole profile and is
 * guarded by the record version, so the current profile is read first and the confirmed fields laid over it.
 */
@Component
class RestClientProfileAdapter implements ClientProfilePort {

    private final RestClient http;
    private final String baseUrl;
    private final ClientManagementCredentials credentials;

    private final CircuitBreaker breaker;

    RestClientProfileAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, CrmProperties properties,
                             ClientManagementCredentials credentials, CircuitBreakerRegistry breakers) {
        this.http = http;
        this.baseUrl = properties.clientManagementBaseUrl();
        this.credentials = credentials;
        this.breaker = breakers.circuitBreaker(CircuitBreakerConfiguration.CLIENT_MANAGEMENT);
    }

    @Override
    public void apply(UUID clientId, ProfileChanges changes) {
        Consumer<HttpHeaders> caller = credentials.forCaller().orElseThrow(() -> new ProfileUpdateException(
            ProfileUpdateException.Reason.UNAVAILABLE, "No access token to update the client with", null));
        URI uri = UriComponentsBuilder.fromUriString(baseUrl + "/api/v1/clients/{id}").build(clientId);
        try {
            CurrentProfile current = breaker.executeSupplier(() -> http.get().uri(uri).headers(caller)
                .header("X-CRM-User-Initiated", "true").retrieve().body(CurrentProfile.class));
            if (current == null) {
                throw new ProfileUpdateException(ProfileUpdateException.Reason.UNAVAILABLE, "Client Management returned no profile", null);
            }
            breaker.executeSupplier(() -> http.put().uri(uri).headers(caller).header("X-CRM-User-Initiated", "true")
                .contentType(MediaType.APPLICATION_JSON).body(merged(current, changes)).retrieve().toBodilessEntity());
        } catch (CallNotPermittedException e) {
            throw new ProfileUpdateException(ProfileUpdateException.Reason.UNAVAILABLE, "Client Management could not be reached", e);
        } catch (RestClientResponseException e) {
            throw failure(e);
        } catch (RestClientException e) {
            throw new ProfileUpdateException(ProfileUpdateException.Reason.UNAVAILABLE, "Client Management could not be reached", e);
        }
    }

    private static Map<String, Object> merged(CurrentProfile current, ProfileChanges changes) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("recordVersion", current.recordVersion());
        body.put("firstName", pick(changes.firstName(), current.firstName()));
        body.put("lastName", pick(changes.lastName(), current.lastName()));
        body.put("dateOfBirth", current.dateOfBirth());
        body.put("gender", current.gender());
        body.put("email", pick(changes.email(), current.email()));
        body.put("phoneNumber", pick(changes.phoneNumber(), current.phoneNumber()));
        body.put("address", pick(changes.address(), current.address()));
        body.put("city", pick(changes.city(), current.city()));
        body.put("state", pick(changes.state(), current.state()));
        body.put("country", pick(changes.country(), current.country()));
        body.put("postalCode", pick(changes.postalCode(), current.postalCode()));
        return body;
    }

    private static String pick(String changed, String current) {
        return changed != null ? changed : current;
    }

    private static ProfileUpdateException failure(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        return switch (status) {
            case 403, 404 -> new ProfileUpdateException(ProfileUpdateException.Reason.NOT_VISIBLE, "Client Management answered " + status, e);
            case 409 -> new ProfileUpdateException(ProfileUpdateException.Reason.CONFLICT, "Client Management answered 409", e);
            case 400, 422 -> new ProfileUpdateException(ProfileUpdateException.Reason.REJECTED, "Client Management answered " + status, e);
            default -> new ProfileUpdateException(ProfileUpdateException.Reason.UNAVAILABLE, "Client Management answered " + status, e);
        };
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CurrentProfile(long recordVersion, String firstName, String lastName, String dateOfBirth, String gender,
                                  String email, String phoneNumber, String address, String city, String state, String country,
                                  String postalCode) {
    }
}
