package com.scrooge.crm.clientrequest.domain.context;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** What Client Management lets the signed-in agent see about one client. */
public record ClientRecords(Profile profile, List<Account> accounts, List<Transaction> transactions, boolean moreTransactions) {

    public ClientRecords {
        accounts = List.copyOf(accounts);
        transactions = List.copyOf(transactions);
    }

    public record Profile(UUID clientId, String firstName, String lastName, String email, String phoneNumber,
                          String address, String postalCode, String lifecycle, String verificationStatus, Instant createdAt) {
    }

    public record Account(UUID accountId, String accountType, String accountStatus, LocalDate openingDate, String currency) {
    }

    public record Transaction(UUID transactionId, UUID accountId, String type, BigDecimal amount, String currency,
                              Instant occurredAt, String status, String bankTransactionId) {
    }
}
