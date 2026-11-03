package com.scrooge.crm.clientrequest.infrastructure.crm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * The agent's clients, read from Client Management with the agent's own bearer token, so only clients
 * that service lets this agent see can ever match an email. There is no machine-to-machine client
 * listing yet. Each failure is logged with its kind and status only, never the token or a client's details.
 */
@Component
class RestClientDirectoryAdapter implements ClientDirectoryPort {

    private static final Logger log = LoggerFactory.getLogger(RestClientDirectoryAdapter.class);
    private static final int PAGE_SIZE = 100;
    /** 2,000 clients. An agent with more would need a by-email lookup endpoint instead of a listing. */
    private static final int MAX_PAGES = 20;

    private final RestClient http;
    private final String baseUrl;
    private final ClientManagementCredentials credentials;

    private final CircuitBreaker breaker;

    RestClientDirectoryAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, CrmProperties properties,
                               ClientManagementCredentials credentials, CircuitBreakerRegistry breakers) {
        this.http = http;
        this.baseUrl = properties.clientManagementBaseUrl();
        this.credentials = credentials;
        this.breaker = breakers.circuitBreaker(CircuitBreakerConfiguration.CLIENT_MANAGEMENT);
    }

    @Override
    public List<ClientContact> myClients() {
        var caller = credentials.forCaller().orElseThrow(() -> noToken("the agent's clients"));
        List<ClientContact> clients = new ArrayList<>();
        for (int page = 0; page < MAX_PAGES; page++) {
            ClientPage result;
            int current = page;
            try {
                result = breaker.executeSupplier(() -> http.get()
                    .uri(baseUrl + "/api/v1/clients?page={page}&size={size}", current, PAGE_SIZE)
                    .headers(caller)
                    .header("X-CRM-User-Initiated", "true")
                    .retrieve().body(ClientPage.class));
            } catch (CallNotPermittedException e) {
                throw breakerOpen("the agent's clients", e);
            } catch (RestClientException e) {
                throw unavailable("the agent's clients", e);
            }
            if (result == null || result.items() == null) {
                break;
            }
            for (ClientView client : result.items()) {
                if (client.email() != null && !client.email().isBlank()) {
                    clients.add(new ClientContact(client.clientId(), name(client), client.email().strip().toLowerCase(Locale.ROOT)));
                }
            }
            if (result.page() == null || page + 1 >= result.page().totalPages()) {
                break;
            }
        }
        return clients;
    }

    @Override
    public Optional<ClientContact> myClient(String clientId) {
        var caller = credentials.forCaller().orElseThrow(() -> noToken("one of the agent's clients"));
        ClientView client;
        try {
            client = breaker.executeSupplier(() -> http.get()
                .uri(baseUrl + "/api/v1/clients/{id}", clientId)
                .headers(caller)
                .header("X-CRM-User-Initiated", "true")
                .retrieve().body(ClientView.class));
        } catch (CallNotPermittedException e) {
            throw breakerOpen("one of the agent's clients", e);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404 || e.getStatusCode().value() == 403) {
                return Optional.empty();
            }
            throw unavailable("one of the agent's clients", e);
        } catch (RestClientException e) {
            throw unavailable("one of the agent's clients", e);
        }
        if (client == null || client.email() == null || client.email().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new ClientContact(client.clientId(), name(client), client.email().strip().toLowerCase(Locale.ROOT)));
    }

    private static MailboxException.DirectoryUnavailable noToken(String what) {
        log.warn("Could not read {} from Client Management: the request carries no access token", what);
        return new MailboxException.DirectoryUnavailable("Sign in again: no access token to read your clients with", null);
    }

    /** After repeated failures Client Management is not called for a while; it is answered as unreachable. */
    private static MailboxException.DirectoryUnavailable breakerOpen(String what, CallNotPermittedException e) {
        log.warn("Did not read {} from Client Management: its circuit breaker is open", what);
        return new MailboxException.DirectoryUnavailable("Client Management could not be reached", e);
    }

    /** A status Client Management answered, or the kind of failure when it did not answer, such as a timeout. */
    private static MailboxException.DirectoryUnavailable unavailable(String what, RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            log.warn("Could not read {} from Client Management: it answered {}", what, status);
            return new MailboxException.DirectoryUnavailable("Client Management answered " + status, e);
        }
        log.warn("Could not read {} from Client Management: {}", what, NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
        return new MailboxException.DirectoryUnavailable("Client Management could not be reached", e);
    }

    private static String name(ClientView client) {
        return ((client.firstName() == null ? "" : client.firstName()) + " "
            + (client.lastName() == null ? "" : client.lastName())).strip();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ClientPage(List<ClientView> items, PageView page) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PageView(int totalPages) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ClientView(String clientId, String firstName, String lastName, String email) {
    }
}
