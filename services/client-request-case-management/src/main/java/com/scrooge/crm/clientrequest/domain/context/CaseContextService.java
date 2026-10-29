package com.scrooge.crm.clientrequest.domain.context;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseMessage;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.context.ClientRecords.Transaction;
import com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNote;
import com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNoteRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * Builds a case's client context. Records are read live as the signed-in agent, never copied, so they
 * are current and Client Management keeps deciding who may see them. Not transactional: the case is
 * read first, then Client Management is called without holding a database connection.
 */
@Service
public class CaseContextService {

    static final Duration HISTORY = Duration.ofDays(90);
    static final int RECENT_TRANSACTIONS = 15;

    private final CaseService cases;
    private final ClientRecordsPort records;
    private final CaseMeetingNoteRepository meetingNotes;
    private final Clock clock;

    public CaseContextService(CaseService cases, ClientRecordsPort records, CaseMeetingNoteRepository meetingNotes, Clock clock) {
        this.cases = cases;
        this.records = records;
        this.meetingNotes = meetingNotes;
        this.clock = clock;
    }

    public CaseContext contextFor(String caseNumber, String agentId) {
        return contextFor(cases.get(caseNumber, agentId), agentId);
    }

    public CaseContext contextFor(CaseDetail detail, String agentId) {
        List<CaseMeetingNote> notes = meetingNotes.findByCaseIdAndRemovedAtIsNullOrderByStartedAtDesc(detail.view().requestCase().id());
        return build(detail, agentId, notes).withMeetings(notes);
    }

    private CaseContext build(CaseDetail detail, String agentId, List<CaseMeetingNote> notes) {
        RequestCase requestCase = detail.view().requestCase();
        List<CaseContext.PastCase> past = cases.otherCasesForClient(requestCase.caseNumber(), agentId).stream()
            .map(c -> new CaseContext.PastCase(c.caseNumber(), c.category(), c.status(), c.subject(), c.createdAt()))
            .toList();
        UUID clientId = clientId(requestCase.clientRef());
        if (clientId == null) {
            return unavailable(CaseContext.Status.NOT_LINKED,
                "This case's client reference is not a Client Management client, so no records can be shown.", past);
        }
        Instant now = clock.instant();
        ClientRecords found;
        try {
            found = records.load(clientId, now.minus(HISTORY));
        } catch (ClientRecordsException e) {
            return e.reason() == ClientRecordsException.Reason.NOT_VISIBLE
                ? unavailable(CaseContext.Status.NOT_VISIBLE, "Client Management does not show you this client.", past)
                : unavailable(CaseContext.Status.UNAVAILABLE, "Client Management could not be reached. Try again shortly.", past);
        }
        Set<BigDecimal> mentioned = TransactionInsights.amountsMentioned(clientWords(requestCase, detail.messages(), notes));
        List<Observation> observations = TransactionInsights.observe(found.transactions(), mentioned, now);
        return new CaseContext(CaseContext.Status.AVAILABLE, null, found, observations,
            relevant(found.transactions(), observations), past);
    }

    /** Transactions the observations point at, then the most recent ones, newest first, without repeats. */
    static List<Transaction> relevant(List<Transaction> transactions, List<Observation> observations) {
        Map<UUID, Transaction> byId = transactions.stream()
            .collect(Collectors.toMap(Transaction::transactionId, Function.identity(), (a, b) -> a));
        Set<Transaction> chosen = new LinkedHashSet<>();
        observations.stream().flatMap(o -> o.transactionIds().stream()).map(byId::get).filter(t -> t != null).forEach(chosen::add);
        Comparator<Transaction> newestFirst = Comparator.comparing(Transaction::occurredAt).reversed();
        transactions.stream().sorted(newestFirst).limit(RECENT_TRANSACTIONS).forEach(chosen::add);
        return chosen.stream().sorted(newestFirst).toList();
    }

    /** What the client wrote, and the quotes kept from meetings, which are the client's own words by construction. */
    private static String clientWords(RequestCase requestCase, List<CaseMessage> messages, List<CaseMeetingNote> notes) {
        return Stream.of(
                Stream.of(requestCase.subject(), requestCase.details()),
                messages.stream().filter(m -> m.direction() == CaseMessage.Direction.INBOUND).map(CaseMessage::bodyText),
                notes.stream().flatMap(n -> n.facts().statements().stream()).map(statement -> statement.quote()))
            .flatMap(stream -> stream)
            .filter(text -> text != null)
            .collect(Collectors.joining("\n"));
    }

    private static UUID clientId(String clientRef) {
        try {
            return clientRef == null ? null : UUID.fromString(clientRef.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static CaseContext unavailable(CaseContext.Status status, String message, List<CaseContext.PastCase> past) {
        return new CaseContext(status, message, null, List.of(), List.of(), past);
    }
}
