package com.scrooge.crm.clientrequest.infrastructure.crm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The agent's clients, read from Client Management with the agent's own bearer token, so only clients
 * that service lets this agent see can ever match an email. The same token forwarding Meeting Copilot
 * uses; there is no machine-to-machine client listing yet.
 */
@Component
class RestClientDirectoryAdapter implements ClientDirectoryPort {

    private static final int PAGE_SIZE = 100;
    /** 2,000 clients. An agent with more would need a by-email lookup endpoint instead of a listing. */
    private static final int MAX_PAGES = 20;

    private final RestClient http;
    private final String baseUrl;

    RestClientDirectoryAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, CrmProperties properties) {
        this.http = http;
        this.baseUrl = properties.clientManagementBaseUrl();
    }

    @Override
    public List<ClientContact> myClients() {
        String authorization = callerAuthorization();
        List<ClientContact> clients = new ArrayList<>();
        for (int page = 0; page < MAX_PAGES; page++) {
            ClientPage result;
            try {
                result = http.get()
                    .uri(baseUrl + "/api/v1/clients?page={page}&size={size}", page, PAGE_SIZE)
                    .header(HttpHeaders.AUTHORIZATION, authorization)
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
                    String name = ((client.firstName() == null ? "" : client.firstName()) + " "
                        + (client.lastName() == null ? "" : client.lastName())).strip();
                    clients.add(new ClientContact(client.clientId(), name, client.email().strip().toLowerCase(Locale.ROOT)));
                }
            }
            if (result.page() == null || page + 1 >= result.page().totalPages()) {
                break;
            }
        }
        return clients;
    }

    private static String callerAuthorization() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.startsWith("Bearer ")) {
                return header;
            }
        }
        throw new MailboxException.DirectoryUnavailable("Sign in again: no access token to read your clients with", null);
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
