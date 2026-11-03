package com.scrooge.crm.clientrequest.infrastructure.crm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.clientrequest.domain.context.ClientRecords;
import com.scrooge.crm.clientrequest.domain.context.ClientRecordsException;
import com.scrooge.crm.clientrequest.domain.context.ClientRecordsPort;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * A client's profile, accounts and recent transactions from Client Management, read as the signed-in
 * agent. A 403 or 404 means this agent may not see the client; Client Management answers both the
 * same way on purpose, so they are not told apart here either.
 */
@Component
class RestClientRecordsAdapter implements ClientRecordsPort {

    private static final int PAGE_SIZE = 100;
    /** 300 transactions: three months of an ordinary account. Older history is a separate question. */
    private static final int MAX_TRANSACTION_PAGES = 3;

    private final RestClient http;
    private final String baseUrl;
    private final ClientManagementCredentials credentials;

    private final CircuitBreaker breaker;

    RestClientRecordsAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, CrmProperties properties,
                             ClientManagementCredentials credentials, CircuitBreakerRegistry breakers) {
        this.http = http;
        this.baseUrl = properties.clientManagementBaseUrl();
        this.credentials = credentials;
        this.breaker = breakers.circuitBreaker(CircuitBreakerConfiguration.CLIENT_MANAGEMENT);
    }

    @Override
    public ClientRecords load(UUID clientId, Instant since) {
        Consumer<HttpHeaders> caller = credentials.forCaller().orElseThrow(() -> new ClientRecordsException(
            ClientRecordsException.Reason.UNAVAILABLE, "No access token to read client records with", null));
        ClientView client = get(caller, uri("/api/v1/clients/{id}").build(clientId), ClientView.class);
        AccountPage accounts = get(caller, uri("/api/v1/clients/{id}/accounts")
            .queryParam("page", 0).queryParam("size", PAGE_SIZE).build(clientId), AccountPage.class);

        List<ClientRecords.Transaction> transactions = new ArrayList<>();
        boolean more = false;
        for (int page = 0; page < MAX_TRANSACTION_PAGES; page++) {
            TransactionPage result = get(caller, uri("/api/v1/clients/{id}/transactions")
                .queryParam("page", page).queryParam("size", PAGE_SIZE)
                .queryParam("sort", "occurredAt,desc").queryParam("from", since.toString())
                .build(clientId), TransactionPage.class);
            if (result == null || result.items() == null) {
                break;
            }
            result.items().stream().map(TransactionView::toDomain).forEach(transactions::add);
            boolean hasNext = result.page() != null && result.page().hasNext();
            more = hasNext && page + 1 == MAX_TRANSACTION_PAGES;
            if (!hasNext) {
                break;
            }
        }
        return new ClientRecords(client.toDomain(),
            accounts == null || accounts.items() == null ? List.of() : accounts.items().stream().map(AccountView::toDomain).toList(),
            transactions, more);
    }

    private UriComponentsBuilder uri(String path) {
        return UriComponentsBuilder.fromUriString(baseUrl + path);
    }

    private <T> T get(Consumer<HttpHeaders> caller, URI uri, Class<T> type) {
        try {
            return breaker.executeSupplier(() -> http.get().uri(uri).headers(caller).header("X-CRM-User-Initiated", "true")
                .retrieve().body(type));
        } catch (CallNotPermittedException e) {
            throw new ClientRecordsException(ClientRecordsException.Reason.UNAVAILABLE, "Client Management could not be reached", e);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 403 || status == 404) {
                throw new ClientRecordsException(ClientRecordsException.Reason.NOT_VISIBLE, "Client Management answered " + status, e);
            }
            throw new ClientRecordsException(ClientRecordsException.Reason.UNAVAILABLE, "Client Management answered " + status, e);
        } catch (RestClientException e) {
            throw new ClientRecordsException(ClientRecordsException.Reason.UNAVAILABLE, "Client Management could not be reached", e);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ClientView(UUID clientId, String firstName, String lastName, String email, String phoneNumber,
                              String address, String postalCode, String lifecycle, String verificationStatus, Instant createdAt) {
        ClientRecords.Profile toDomain() {
            return new ClientRecords.Profile(clientId, firstName, lastName, email, phoneNumber, address, postalCode,
                lifecycle, verificationStatus, createdAt);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record AccountPage(List<AccountView> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record AccountView(UUID accountId, String accountType, String accountStatus, LocalDate openingDate, String currency) {
        ClientRecords.Account toDomain() {
            return new ClientRecords.Account(accountId, accountType, accountStatus, openingDate, currency);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TransactionPage(List<TransactionView> items, PageView page) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PageView(boolean hasNext) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TransactionView(UUID transactionId, UUID accountId, String type, BigDecimal amount, String currency,
                                   Instant occurredAt, String status, String bankTransactionId) {
        ClientRecords.Transaction toDomain() {
            return new ClientRecords.Transaction(transactionId, accountId, type, amount, currency, occurredAt, status, bankTransactionId);
        }
    }
}
