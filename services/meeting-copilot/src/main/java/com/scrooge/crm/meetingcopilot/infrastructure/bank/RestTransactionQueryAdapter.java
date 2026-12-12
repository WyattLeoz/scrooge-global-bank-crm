package com.scrooge.crm.meetingcopilot.infrastructure.bank;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionQueryPort;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionStatus;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionType;
import com.scrooge.crm.meetingcopilot.infrastructure.config.TransactionProperties;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * The real transaction-service reader: {@code GET /internal/v1/clients/{id}/transactions} with the
 * copilot's service credential. Contract (transaction-management, commit 0974e5c): items carry
 * transactionId, clientId, transactionType (DEPOSIT|WITHDRAWAL), amount, transactionDate and status
 * (COMPLETED|PENDING|FAILED) - no currency, no description - and the page is newest first.
 *
 * <p>The service authorises no individual Agent, so the caller must already hold a
 * {@code ClientAccessGrant} for the client (see {@link TransactionQueryPort}).
 *
 * <p>ponytail: reads a single page of at most {@link #PAGE_SIZE} rows, newest first. A client with more
 * activity than that inside the lookback window is summarised from the most recent {@link #PAGE_SIZE};
 * paging on is the upgrade if that ever matters.
 */
@Component
class RestTransactionQueryAdapter implements TransactionQueryPort {

    private static final Logger log = LoggerFactory.getLogger(RestTransactionQueryAdapter.class);

    private static final int PAGE_SIZE = 100;

    private final TransactionProperties properties;
    private final MachineTokenProvider tokens;
    private final RestClient restClient;

    RestTransactionQueryAdapter(
            @Qualifier(TransactionRestClientConfig.TRANSACTIONS) RestClient restClient,
            TransactionProperties properties, MachineTokenProvider tokens) {
        this.restClient = Objects.requireNonNull(restClient, "restClient");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.tokens = Objects.requireNonNull(tokens, "tokens");
    }

    @Override
    public boolean isAvailable() {
        return properties.isConfigured();
    }

    @Override
    public List<TransactionSummary> summarize(UUID clientId, Instant since) {
        if (!properties.isConfigured()) {
            throw new SourceUnavailableException(Reason.NOT_CONNECTED, "transaction service is not configured");
        }
        Page page = fetch(clientId, false);
        if (page == null || page.items() == null) {
            return List.of();
        }
        return page.items().stream()
                .map(RestTransactionQueryAdapter::toSummary)
                .filter(Objects::nonNull)
                .filter(row -> !row.occurredAt().isBefore(since))
                .toList();
    }

    private Page fetch(UUID clientId, boolean retried) {
        try {
            return restClient.get()
                    .uri("/internal/v1/clients/{clientId}/transactions?page=0&size={size}&sort=transactionDate,desc", clientId, PAGE_SIZE)
                    .headers(headers -> headers.setBearerAuth(tokens.accessToken()))
                    .retrieve()
                    .body(Page.class);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 401 && !retried) {
                tokens.invalidate(); // a token revoked or rotated mid-cache: get a fresh one once
                return fetch(clientId, true);
            }
            throw new SourceUnavailableException(switch (status) {
                case 401, 403 -> Reason.PERMISSION_MISSING;
                case 429 -> Reason.RATE_LIMITED;
                default -> Reason.PROVIDER_ERROR;
            }, "transaction service answered " + status, e);
        } catch (ResourceAccessException e) {
            throw new SourceUnavailableException(Reason.TIMED_OUT, "transaction service unreachable", e);
        } catch (RestClientException e) {
            throw new SourceUnavailableException(Reason.PROVIDER_ERROR, "transaction service response unreadable", e);
        }
    }

    /** A row this module cannot map is skipped, never guessed at: an unknown type or status is not coerced. */
    private static TransactionSummary toSummary(Row row) {
        try {
            return new TransactionSummary(row.transactionId(),
                    TransactionType.valueOf(row.transactionType().toUpperCase(Locale.ROOT)), row.amount(),
                    TransactionStatus.valueOf(row.status().toUpperCase(Locale.ROOT)), row.transactionDate());
        } catch (RuntimeException e) {
            log.warn("transaction row skipped: not in the contract this module reads ({})", e.getClass().getSimpleName());
            return null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Page(List<Row> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Row(UUID transactionId, String transactionType, BigDecimal amount, Instant transactionDate, String status) {
    }
}
