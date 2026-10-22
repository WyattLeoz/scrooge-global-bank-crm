package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.context.CaseContext;
import com.scrooge.crm.clientrequest.domain.context.ClientRecords;
import com.scrooge.crm.clientrequest.domain.context.Observation;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** A case's client context. {@code client}, {@code accounts} and {@code transactions} are empty unless status is AVAILABLE. */
public record CaseContextResponse(
    CaseContext.Status status,
    String message,
    ClientResponse client,
    List<AccountResponse> accounts,
    List<ObservationResponse> observations,
    List<TransactionResponse> transactions,
    boolean moreTransactions,
    List<PastCaseResponse> pastCases
) {

    public static CaseContextResponse from(CaseContext context) {
        ClientRecords records = context.records();
        List<PastCaseResponse> past = context.pastCases().stream()
            .map(c -> new PastCaseResponse(c.caseNumber(), c.category(), c.status(), c.subject(), c.createdAt()))
            .toList();
        if (records == null) {
            return new CaseContextResponse(context.status(), context.message(), null, List.of(), List.of(), List.of(), false, past);
        }
        Map<UUID, ClientRecords.Account> accounts = records.accounts().stream()
            .collect(Collectors.toMap(ClientRecords.Account::accountId, Function.identity(), (a, b) -> a));
        Set<UUID> flagged = context.observations().stream().flatMap(o -> o.transactionIds().stream()).collect(Collectors.toSet());
        ClientRecords.Profile p = records.profile();
        return new CaseContextResponse(
            context.status(), null,
            new ClientResponse(p.clientId(), p.firstName(), p.lastName(), p.email(), p.phoneNumber(), p.address(),
                p.postalCode(), p.lifecycle(), p.verificationStatus(), p.createdAt()),
            records.accounts().stream()
                .map(a -> new AccountResponse(a.accountId(), a.accountType(), a.accountStatus(), a.openingDate(), a.currency()))
                .toList(),
            context.observations().stream().map(ObservationResponse::from).toList(),
            context.relevantTransactions().stream().map(t -> new TransactionResponse(
                t.transactionId(), t.accountId(),
                accounts.containsKey(t.accountId()) ? accounts.get(t.accountId()).accountType() : null,
                t.type(), t.amount(), t.currency(), t.occurredAt(), t.status(), flagged.contains(t.transactionId())))
                .toList(),
            records.moreTransactions(),
            past);
    }

    public record ClientResponse(UUID clientId, String firstName, String lastName, String email, String phoneNumber,
                                 String address, String postalCode, String lifecycle, String verificationStatus, Instant clientSince) {
    }

    public record AccountResponse(UUID accountId, String accountType, String accountStatus, LocalDate openingDate, String currency) {
    }

    public record ObservationResponse(Observation.Kind kind, String summary, List<UUID> transactionIds) {
        static ObservationResponse from(Observation observation) {
            return new ObservationResponse(observation.kind(), observation.summary(), observation.transactionIds());
        }
    }

    /** @param highlighted true when an observation points at this transaction */
    public record TransactionResponse(UUID transactionId, UUID accountId, String accountType, String type, BigDecimal amount,
                                      String currency, Instant occurredAt, String status, boolean highlighted) {
    }

    public record PastCaseResponse(String caseNumber, RequestCategory category, CaseStatus status, String subject, Instant createdAt) {
    }
}
