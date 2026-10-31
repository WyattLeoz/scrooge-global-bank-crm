package com.scrooge.crm.clientrequest.infrastructure.crm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * The agent's clients, read from Client Management with the agent's own bearer token, so only clients
 * that service lets this agent see can ever match an email. There is no machine-to-machine client
 * listing yet.
 */
@Component
class RestClientDirectoryAdapter implements ClientDirectoryPort {

    private static final int PAGE_SIZE = 100;
    /** 2,000 clients. An agent with more would need a by-email lookup endpoint instead of a listing. */
    private static final int MAX_PAGES = 20;

    private final RestClient http;
    private final String baseUrl;
    private final ClientManagementCredentials credentials;

    RestClientDirectoryAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, CrmProperties properties,
                               ClientManagementCredentials credentials) {
        this.http = http;
        this.baseUrl = properties.clientManagementBaseUrl();
        this.credentials = credentials;
    }

    @Override
    public List<ClientContact> myClients() {
        var caller = credentials.forCaller().orElseThrow(() ->
            new MailboxException.DirectoryUnavailable("Sign in again: no access token to read your clients with", null));
        List<ClientContact> clients = new ArrayList<>();
        for (int page = 0; page < MAX_PAGES; page++) {
            ClientPage result;
            try {
                result = http.get()
                    .uri(baseUrl + "/api/v1/clients?page={page}&size={size}", page, PAGE_SIZE)
                    .headers(caller)
                    .header("X-CRM-User-Initiated", "true")
                    .retrieve().body(ClientPage.class);
            } catch (RestClientResponseException e) {
                throw new MailboxException.DirectoryUnavailable("Client Management answered " + e.getStatusCode().value(), e);
            } catch (RestClientException e) {
                throw new MailboxException.DirectoryUnavailable("Client Management could not be reached", e);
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
        var caller = credentials.forCaller().orElseThrow(() ->
            new MailboxException.DirectoryUnavailable("Sign in again: no access token to read your client with", null));
        ClientView client;
        try {
            client = http.get()
                .uri(baseUrl + "/api/v1/clients/{id}", clientId)
                .headers(caller)
                .header("X-CRM-User-Initiated", "true")
                .retrieve().body(ClientView.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404 || e.getStatusCode().value() == 403) {
                return Optional.empty();
            }
            throw new MailboxException.DirectoryUnavailable("Client Management answered " + e.getStatusCode().value(), e);
        } catch (RestClientException e) {
            throw new MailboxException.DirectoryUnavailable("Client Management could not be reached", e);
        }
        if (client == null || client.email() == null || client.email().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new ClientContact(client.clientId(), name(client), client.email().strip().toLowerCase(Locale.ROOT)));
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
