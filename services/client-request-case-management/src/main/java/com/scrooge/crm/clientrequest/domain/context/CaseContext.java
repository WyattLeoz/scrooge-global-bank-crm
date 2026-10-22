package com.scrooge.crm.clientrequest.domain.context;

import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.context.ClientRecords.Transaction;
import java.time.Instant;
import java.util.List;

/**
 * Everything the agent needs beside a case: the client's records, what rules found in them, and the
 * client's other cases. When the records cannot be shown, {@code status} says why and the rest is empty.
 */
public record CaseContext(
    Status status,
    String message,
    ClientRecords records,
    List<Observation> observations,
    List<Transaction> relevantTransactions,
    List<PastCase> pastCases
) {

    public enum Status { AVAILABLE, NOT_LINKED, NOT_VISIBLE, UNAVAILABLE }

    public CaseContext {
        observations = List.copyOf(observations);
        relevantTransactions = List.copyOf(relevantTransactions);
        pastCases = List.copyOf(pastCases);
    }

    public record PastCase(String caseNumber, RequestCategory category, CaseStatus status, String subject, Instant createdAt) {
    }
}
