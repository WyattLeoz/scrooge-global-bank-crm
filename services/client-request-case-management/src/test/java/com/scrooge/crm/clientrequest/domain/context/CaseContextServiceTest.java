package com.scrooge.crm.clientrequest.domain.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseView;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CaseContextServiceTest {

    static final Instant NOW = TransactionInsightsTest.NOW;
    static final UUID CLIENT = UUID.randomUUID();

    final CaseService cases = mock(CaseService.class);
    final ClientRecordsPort records = mock(ClientRecordsPort.class);
    final com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNoteRepository notes =
        mock(com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNoteRepository.class);
    final CaseContextService service = new CaseContextService(cases, records, notes, Clock.fixed(NOW, ZoneOffset.UTC));

    RequestCase earlier;

    @BeforeEach
    void setUp() {
        earlier = RequestCase.open("CASE-2026-7", RequestCategory.GENERAL_ENQUIRY, "Priya Nair", CLIENT.toString(), "Opening hours", java.util.UUID.randomUUID(), NOW);
        when(cases.otherCasesForClient(any(), any())).thenReturn(List.of(earlier));
    }

    static CaseDetail detail(String clientRef, String details) {
        RequestCase requestCase = RequestCase.open("CASE-2026-9", RequestCategory.TRANSACTION_DISPUTE, "Priya Nair", clientRef, details, java.util.UUID.randomUUID(), NOW);
        return new CaseDetail(new CaseView(requestCase, false, EnumSet.noneOf(CaseStatus.class), false), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    static ClientRecords records(ClientRecords.Transaction... transactions) {
        return new ClientRecords(new ClientRecords.Profile(CLIENT, "Priya", "Nair", "priya@example.com", "+6591234567",
            "8 Sengkang East Way", "548595", "ACTIVE", "APPROVED", NOW),
            List.of(new ClientRecords.Account(TransactionInsightsTest.CHECKING, "Checking", "Active", null, "SGD")),
            List.of(transactions), false);
    }

    @Test
    void findsTheChargesTheClientWroteAboutAndListsTheirOtherCases() {
        Instant at = Instant.parse("2026-10-12T11:42:00Z");
        var first = TransactionInsightsTest.tx(TransactionInsightsTest.CHECKING, "WITHDRAWAL", "89.90", "COMPLETED", at);
        var second = TransactionInsightsTest.tx(TransactionInsightsTest.CHECKING, "WITHDRAWAL", "89.90", "COMPLETED", at.plusSeconds(60));
        var coffee = TransactionInsightsTest.tx(TransactionInsightsTest.CHECKING, "WITHDRAWAL", "6.20", "COMPLETED", NOW.minusSeconds(3600));
        when(records.load(CLIENT, NOW.minus(CaseContextService.HISTORY))).thenReturn(records(first, second, coffee));

        CaseContext context = service.contextFor(detail(CLIENT.toString(), "I was charged S$89.90 twice"), "agent-1");

        assertThat(context.status()).isEqualTo(CaseContext.Status.AVAILABLE);
        assertThat(context.observations()).extracting(Observation::kind)
            .containsExactly(Observation.Kind.AMOUNT_MENTIONED, Observation.Kind.POSSIBLE_DUPLICATE);
        assertThat(context.relevantTransactions()).containsExactly(coffee, second, first);
        assertThat(context.pastCases()).singleElement().extracting(CaseContext.PastCase::caseNumber).isEqualTo("CASE-2026-7");
    }

    @Test
    void aFreeTextClientReferenceIsNotLinkedAndNothingIsFetched() {
        CaseContext context = service.contextFor(detail("CLI-1001", "Hello"), "agent-1");

        assertThat(context.status()).isEqualTo(CaseContext.Status.NOT_LINKED);
        assertThat(context.records()).isNull();
        assertThat(context.pastCases()).hasSize(1);
        verifyNoInteractions(records);
    }

    @Test
    void aClientTheAgentMayNotSeeAndAnOutageAreToldApart() {
        when(records.load(any(), any()))
            .thenThrow(new ClientRecordsException(ClientRecordsException.Reason.NOT_VISIBLE, "403", null))
            .thenThrow(new ClientRecordsException(ClientRecordsException.Reason.UNAVAILABLE, "503", null));

        assertThat(service.contextFor(detail(CLIENT.toString(), "x"), "agent-1").status()).isEqualTo(CaseContext.Status.NOT_VISIBLE);
        assertThat(service.contextFor(detail(CLIENT.toString(), "x"), "agent-1").status()).isEqualTo(CaseContext.Status.UNAVAILABLE);
    }

    @Test
    void keepsAtMostTheRecentTransactionsBesidesTheFlaggedOnes() {
        var many = new ClientRecords.Transaction[40];
        for (int i = 0; i < many.length; i++) {
            many[i] = TransactionInsightsTest.tx(TransactionInsightsTest.CHECKING, "WITHDRAWAL", (10 + i) + ".00", "COMPLETED", NOW.minusSeconds(86400L * (i + 1)));
        }
        when(records.load(any(), any())).thenReturn(records(many));

        CaseContext context = service.contextFor(detail(CLIENT.toString(), "about the S$49.00 charge"), "agent-1");

        assertThat(context.relevantTransactions()).hasSize(CaseContextService.RECENT_TRANSACTIONS + 1).contains(many[39]);
    }

    @Test
    void anAmountTheClientSaidInAMeetingMatchesTheirTransactions() {
        var charge = TransactionInsightsTest.tx(TransactionInsightsTest.CHECKING, "WITHDRAWAL", "89.90", "COMPLETED", NOW.minusSeconds(3600));
        when(records.load(CLIENT, NOW.minus(CaseContextService.HISTORY))).thenReturn(records(charge));
        var detail = detail(CLIENT.toString(), "Please look at my card");
        var facts = new com.scrooge.crm.clientrequest.domain.meetings.MeetingFacts("Charge discussed.",
            List.of(new com.scrooge.crm.clientrequest.domain.meetings.MeetingFacts.Statement(
                com.scrooge.crm.clientrequest.domain.meetings.StatementType.TRANSACTION_DETAILS, "I was charged S$89.90 at Kopi Corner", 12)),
            List.of(), List.of(), List.of());
        var note = new com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNote(detail.view().requestCase().id(),
            new com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNote.Meeting("t1", null, "Call", NOW.minusSeconds(86400), 300, null),
            facts, "model-1", "agent-1", NOW);
        when(notes.findByCaseIdAndRemovedAtIsNullOrderByStartedAtDesc(detail.view().requestCase().id())).thenReturn(List.of(note));

        CaseContext context = service.contextFor(detail, "agent-1");

        assertThat(context.observations()).extracting(Observation::kind).contains(Observation.Kind.AMOUNT_MENTIONED);
        assertThat(context.meetings()).containsExactly(note);
    }
}
