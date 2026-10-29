package com.scrooge.crm.clientrequest.domain.context;

import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.context.ClientRecords.Transaction;
import com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNote;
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
    List<PastCase> pastCases,
    List<CaseMeetingNote> meetings
) {

    public enum Status { AVAILABLE, NOT_LINKED, NOT_VISIBLE, UNAVAILABLE }

    public CaseContext {
        observations = List.copyOf(observations);
        relevantTransactions = List.copyOf(relevantTransactions);
        pastCases = List.copyOf(pastCases);
        meetings = List.copyOf(meetings);
    }

    public CaseContext(Status status, String message, ClientRecords records, List<Observation> observations,
                       List<Transaction> relevantTransactions, List<PastCase> pastCases) {
        this(status, message, records, observations, relevantTransactions, pastCases, List.of());
    }

    /** The same context with the case's stored meeting notes, whatever the state of the client's records. */
    public CaseContext withMeetings(List<CaseMeetingNote> notes) {
        return new CaseContext(status, message, records, observations, relevantTransactions, pastCases, notes);
    }

    public record PastCase(String caseNumber, RequestCategory category, CaseStatus status, String subject, Instant createdAt) {
    }
}
