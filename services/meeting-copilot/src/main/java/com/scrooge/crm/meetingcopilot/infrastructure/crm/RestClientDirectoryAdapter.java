package com.scrooge.crm.meetingcopilot.infrastructure.crm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.meetingcopilot.domain.access.CrmUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.ClientContact;
import com.scrooge.crm.meetingcopilot.domain.context.ClientDirectoryPort;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * CRM context read from the services that own it, with the Agent's own token:
 * client-management for the profile and record activity, account-management
 * for accounts. Whatever those services refuse to this Agent, the copilot
 * never sees.
 *
 * <p><b>Masking is here, not downstream.</b> Only what an Agent needs to
 * prepare reaches the model: name, relationship status, identity verification
 * status, client-since date, accounts (type, status, opening date, initial
 * deposit) and non-read record activity. NRIC, date of birth, phone, address
 * and email are never put in context text - the email is returned separately
 * by {@link #contact} for connector filtering only.
 *
 * <p>The profile is required (a failure propagates so it is recorded as a
 * failed source); activity and accounts degrade to "left out" with an
 * operational warning, so a flaky secondary service does not blank the profile.
 *
 * <p>Timestamps: the profile and accounts are current state, so they are
 * stamped with the time of the read ("as of now"); activity keeps its real
 * event time.
 */
@Component
public class RestClientDirectoryAdapter implements ClientDirectoryPort {

    private static final Logger log = LoggerFactory.getLogger(RestClientDirectoryAdapter.class);

    private static final int ACTIVITY_PAGE_SIZE = 20;
    private static final int MAX_ACTIVITY_ITEMS = 10;
    private static final int ACCOUNT_PAGE_SIZE = 20;

    private final Clock clock;
    private final RestClient clientManagement;
    private final RestClient accountManagement;

    public RestClientDirectoryAdapter(
            Clock clock,
            @Qualifier(CrmRestClientConfig.CLIENT_MANAGEMENT) RestClient clientManagement,
            @Qualifier(CrmRestClientConfig.ACCOUNT_MANAGEMENT) RestClient accountManagement) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.clientManagement = Objects.requireNonNull(clientManagement, "clientManagement");
        this.accountManagement = Objects.requireNonNull(accountManagement, "accountManagement");
    }

    @Override
    public List<ContextCandidate> gather(UUID clientId) {
        Optional<ClientView> client = fetchClient(clientId);
        if (client.isEmpty()) {
            return List.of();
        }
        Instant asOf = clock.instant();
        List<ContextCandidate> candidates = new ArrayList<>();
        candidates.add(profile(client.get(), asOf));
        candidates.addAll(activity(clientId));
        candidates.addAll(accounts(clientId, asOf));
        return candidates;
    }

    @Override
    public Optional<ClientContact> contact(UUID clientId) {
        return fetchClient(clientId).map(client -> new ClientContact(fullName(client), Objects.toString(client.email(), "")));
    }

    /** Empty when the CRM clearly refuses or does not know this client for the caller; throws if it cannot answer. */
    private Optional<ClientView> fetchClient(UUID clientId) {
        try {
            return Optional.ofNullable(clientManagement.get().uri("/api/v1/clients/{clientId}", clientId)
                    .retrieve().body(ClientView.class));
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 401 || status == 403 || status == 404) {
                return Optional.empty();
            }
            throw new CrmUnavailableException("client-management answered " + status + " to a profile read", e);
        } catch (RestClientException e) {
            throw new CrmUnavailableException("client-management could not be reached for a profile read", e);
        }
    }

    private static ContextCandidate profile(ClientView client, Instant asOf) {
        StringBuilder text = new StringBuilder("Client ").append(fullName(client))
                .append(". Relationship status: ").append(client.lifecycle())
                .append(". Identity verification: ").append(client.verificationStatus());
        if (client.verificationFailureReason() != null && !client.verificationFailureReason().isBlank()) {
            text.append(" (").append(client.verificationFailureReason()).append(')');
        }
        text.append('.');
        if (client.createdAt() != null) {
            text.append(" Client since ").append(client.createdAt().atZone(ZoneOffset.UTC).toLocalDate()).append('.');
        }
        return new ContextCandidate(SourceKind.CRM_PROFILE, "client/" + client.clientId(), asOf, text.toString(), "Client profile", null);
    }

    private List<ContextCandidate> activity(UUID clientId) {
        try {
            ActivityPageView page = clientManagement.get()
                    .uri("/api/v1/clients/{clientId}/activity?page=0&size={size}", clientId, ACTIVITY_PAGE_SIZE)
                    .retrieve().body(ActivityPageView.class);
            if (page == null || page.items() == null) {
                return List.of();
            }
            // READ events are excluded: they are mostly this copilot's own reads, and say nothing about the client.
            return page.items().stream()
                    .filter(event -> event.occurredAt() != null)
                    .filter(event -> !"READ".equalsIgnoreCase(event.action()))
                    .filter(event -> "SUCCESS".equalsIgnoreCase(event.outcome()))
                    .limit(MAX_ACTIVITY_ITEMS)
                    .map(event -> new ContextCandidate(SourceKind.CRM_INTERACTION, "activity/" + event.eventId(),
                            event.occurredAt(),
                            "Record activity (" + event.action() + "): " + Objects.toString(event.description(), ""),
                            "Record activity", null))
                    .toList();
        } catch (RestClientException e) {
            log.warn("client activity left out: {}", e.getClass().getSimpleName());
            return List.of();
        }
    }

    private List<ContextCandidate> accounts(UUID clientId, Instant asOf) {
        try {
            AccountPageView page = accountManagement.get()
                    .uri("/api/v1/clients/{clientId}/accounts?page=0&size={size}", clientId, ACCOUNT_PAGE_SIZE)
                    .retrieve().body(AccountPageView.class);
            if (page == null || page.items() == null) {
                return List.of();
            }
            if (page.items().isEmpty()) {
                return List.of(new ContextCandidate(SourceKind.CRM_PROFILE, "accounts", asOf,
                        "No accounts are on record for this client.", "Accounts", null));
            }
            return page.items().stream()
                    .map(account -> new ContextCandidate(SourceKind.CRM_PROFILE, "account/" + account.accountId(), asOf,
                            "Account: " + account.accountType() + ", " + account.accountStatus()
                                    + ", opened " + account.openingDate()
                                    + ", initial deposit " + account.initialDeposit() + " " + account.currency() + ".",
                            "Account", null))
                    .toList();
        } catch (RestClientException e) {
            log.warn("accounts left out: {}", e.getClass().getSimpleName());
            return List.of();
        }
    }

    private static String fullName(ClientView client) {
        return (Objects.toString(client.firstName(), "") + " " + Objects.toString(client.lastName(), "")).strip();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ClientView(
            UUID clientId, String firstName, String lastName, String email, String lifecycle,
            String verificationStatus, String verificationFailureReason, Instant createdAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ActivityPageView(List<ActivityView> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ActivityView(UUID eventId, String action, String outcome, String description, Instant occurredAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record AccountPageView(List<AccountView> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record AccountView(
            UUID accountId, String accountType, String accountStatus, LocalDate openingDate,
            BigDecimal initialDeposit, String currency) {
    }
}
