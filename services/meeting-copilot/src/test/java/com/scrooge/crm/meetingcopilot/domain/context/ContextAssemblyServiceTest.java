package com.scrooge.crm.meetingcopilot.domain.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionQueryPort;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionStatus;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionType;
import com.scrooge.crm.meetingcopilot.support.FakeClientDirectory;
import com.scrooge.crm.meetingcopilot.support.FakeTransactionQuery;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Uses a fixed {@link Clock}, the test-source {@link FakeClientDirectory} for
 * {@link ClientDirectoryPort} (a fake, so nothing here says anything about
 * the real CRM), a small recording {@link FakeExternalPort} for
 * {@link ExternalContextPort}, and Mockito for the two Spring Data repositories.
 */
class ContextAssemblyServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final ClientContact CONTACT = new ClientContact("Amelia Tan", "amelia.tan@example.test");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ContextBudget budget = new ContextBudget(Duration.ofDays(90), Duration.ofDays(2), 12, 6_000);
    private final MeetingContextSnapshotRepository snapshots = mock(MeetingContextSnapshotRepository.class);
    private final ContextItemRepository items = mock(ContextItemRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    /** Records what it was asked, so a test can prove which email a connector was given. */
    private static final class FakeExternalPort implements ExternalContextPort {
        private final String toolName;
        private final List<ContextCandidate> result;
        private final boolean available;
        private UUID lastAgent;
        private String lastEmail;
        private Instant lastAnchor;
        private int calls;

        FakeExternalPort(String toolName, List<ContextCandidate> result, boolean available) {
            this.toolName = toolName;
            this.result = result;
            this.available = available;
        }

        @Override
        public List<ContextCandidate> gather(UUID agentId, UUID clientId, String clientEmail, Instant anchor) {
            calls++;
            lastAgent = agentId;
            lastEmail = clientEmail;
            lastAnchor = anchor;
            return result;
        }

        @Override
        public String toolName() {
            return toolName;
        }

        @Override
        public boolean isAvailable(UUID agentId) {
            return available;
        }
    }

    private static Meeting meeting(UUID agentId, UUID clientId) {
        return Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600),
                MeetingOrigin.CRM, null, NOW);
    }

    private ContextAssemblyService service(ClientDirectoryPort directory, ExternalContextPort... ports) {
        return service(directory, FakeTransactionQuery.notConfigured(), ports);
    }

    private ContextAssemblyService service(ClientDirectoryPort directory, TransactionQueryPort bank, ExternalContextPort... ports) {
        return new ContextAssemblyService(clock, budget, directory, bank, List.of(ports), snapshots, items, events);
    }

    /** Stubs an empty running snapshot and makes both repositories behave like in-memory storage. */
    private void stubFreshSnapshot(List<ContextItem> persisted) {
        when(snapshots.findFirstByMeetingIdOrderByBuiltAtDesc(any())).thenReturn(Optional.empty());
        when(snapshots.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(items.findBySnapshotIdOrderByOrdinalAsc(any())).thenAnswer(invocation -> List.copyOf(persisted));
        when(items.save(any())).thenAnswer(invocation -> {
            ContextItem saved = invocation.getArgument(0);
            persisted.add(saved);
            return saved;
        });
    }

    @Test
    void gatherForToolNeverPersistsMoreItemsThanTheBudgetAllows() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);

        List<ContextCandidate> manyCrmNotes = IntStream.range(0, 20)
                .mapToObj(i -> new ContextCandidate(
                        SourceKind.CRM_NOTE, "note-" + i, meeting.scheduledStart().minus(Duration.ofHours(i)), "Note " + i))
                .toList();
        stubFreshSnapshot(new ArrayList<>());

        ContextAssemblyService service = service(new FakeClientDirectory().seed(clientId, CONTACT, manyCrmNotes));

        List<ContextItem> surfaced = service.gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_crm").items();

        assertThat(surfaced).hasSize(budget.maxItems());
        assertThat(surfaced.size()).isLessThan(manyCrmNotes.size());
    }

    @Test
    void aCallWhoseRecordsWereCutForTheBudgetSaysSoSoTheModelDoesNotReadItAsNoData() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        List<ContextCandidate> manyCrmNotes = IntStream.range(0, 20)
                .mapToObj(i -> new ContextCandidate(
                        SourceKind.CRM_NOTE, "note-" + i, meeting.scheduledStart().minus(Duration.ofHours(i)), "Note " + i))
                .toList();
        stubFreshSnapshot(new ArrayList<>());

        ToolGatherResult result = service(new FakeClientDirectory().seed(clientId, CONTACT, manyCrmNotes))
                .gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_crm");

        assertThat(result.items()).hasSize(budget.maxItems());
        assertThat(result.isTruncatedByBudget()).isTrue();
        assertThat(result.omittedNote()).isEqualTo("context budget reached - some records omitted");
    }

    @Test
    void aCallWhoseRecordsAllFitIsNotMarkedAsCut() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        List<ContextCandidate> fewNotes = IntStream.range(0, 3)
                .mapToObj(i -> new ContextCandidate(
                        SourceKind.CRM_NOTE, "note-" + i, meeting.scheduledStart().minus(Duration.ofHours(i)), "Note " + i))
                .toList();
        stubFreshSnapshot(new ArrayList<>());

        ToolGatherResult result = service(new FakeClientDirectory().seed(clientId, CONTACT, fewNotes))
                .gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_crm");

        assertThat(result.items()).hasSize(3);
        assertThat(result.isTruncatedByBudget()).isFalse();
        assertThat(result.omittedNote()).isNull();
    }

    @Test
    void aCallWhoseRecordsAreAllOutsideTheRelevanceWindowIsEmptyAndNotMarkedAsCut() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        // Older than the 90-day lookback: excluded for relevance, which is "nothing relevant", not "ran out of room".
        List<ContextCandidate> ancient = List.of(new ContextCandidate(
                SourceKind.CRM_NOTE, "note-old", meeting.scheduledStart().minus(Duration.ofDays(400)), "Ancient note"));
        stubFreshSnapshot(new ArrayList<>());

        ToolGatherResult result = service(new FakeClientDirectory().seed(clientId, CONTACT, ancient))
                .gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_crm");

        assertThat(result.items()).isEmpty();
        assertThat(result.isTruncatedByBudget()).isFalse();
        assertThat(result.isUnavailable()).isFalse();
    }

    @Test
    void gatherForToolRejectsAGrantIssuedForADifferentClient() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        UUID otherClientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);

        ContextAssemblyService service = service(new FakeClientDirectory());

        assertThatThrownBy(() -> service.gatherForTool(new ClientAccessGrant(agentId, otherClientId), meeting, "search_crm"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void gatherForToolAccumulatesAcrossCallsIntoOneRunningSnapshot() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);

        ContextCandidate profile = new ContextCandidate(
                SourceKind.CRM_PROFILE, "client/1", meeting.scheduledStart().minus(Duration.ofDays(1)), "Client Amelia Tan.");
        ContextCandidate calendarEvent = new ContextCandidate(
                SourceKind.CALENDAR_EVENT, "evt-1", meeting.scheduledStart(), "Upcoming meeting confirmed");
        FakeExternalPort calendar = new FakeExternalPort("search_calendar", List.of(calendarEvent), true);

        List<ContextItem> persisted = new ArrayList<>();
        stubFreshSnapshot(persisted);

        ContextAssemblyService service = service(new FakeClientDirectory().seed(clientId, CONTACT, List.of(profile)), calendar);

        service.gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_crm");
        service.gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_calendar");

        assertThat(persisted).extracting(ContextItem::sourceKind)
                .containsExactlyInAnyOrder(SourceKind.CRM_PROFILE, SourceKind.CALENDAR_EVENT);
    }

    @Test
    void anExternalSourceIsQueriedWithTheClientsRegisteredEmailAndNothingElse() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        FakeExternalPort gmail = new FakeExternalPort("search_gmail", List.of(), true);
        stubFreshSnapshot(new ArrayList<>());

        service(new FakeClientDirectory().seed(clientId, CONTACT, List.of()), gmail)
                .gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_gmail");

        assertThat(gmail.calls).isEqualTo(1);
        assertThat(gmail.lastEmail).isEqualTo("amelia.tan@example.test");
        // The connector is asked on behalf of the Agent who is chatting - that is how it finds THEIR connection.
        assertThat(gmail.lastAgent).isEqualTo(agentId);
    }

    @Test
    void anExternalSourceIsNotQueriedWhenTheClientHasNoRegisteredEmail() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        FakeExternalPort gmail = new FakeExternalPort("search_gmail", List.of(), true);
        stubFreshSnapshot(new ArrayList<>());

        // No contact seeded at all, and a contact whose email is blank: both must fail closed.
        FakeClientDirectory noContact = new FakeClientDirectory();
        FakeClientDirectory blankEmail = new FakeClientDirectory().seed(clientId, new ClientContact("Amelia Tan", " "), List.of());

        service(noContact, gmail).gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_gmail");
        service(blankEmail, gmail).gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_gmail");

        assertThat(gmail.calls).isZero();
    }

    @Test
    void aSourceThatIsNotConfiguredIsNeverQueried() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        FakeExternalPort gmail = new FakeExternalPort("search_gmail", List.of(), false);
        stubFreshSnapshot(new ArrayList<>());

        ToolGatherResult result = service(new FakeClientDirectory().seed(clientId, CONTACT, List.of()), gmail)
                .gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_gmail");

        // "Not connected" is reported as unavailable, never as "no emails found", and is not an operational failure.
        assertThat(result.items()).isEmpty();
        assertThat(result.unavailableNote()).isEqualTo("Gmail is not connected");
        assertThat(gmail.calls).isZero();
        verify(events, never()).record(any(), any(), any(), eq("CONNECTOR_FAILED"), any(), any());
    }

    private ContextAssemblyService service(ContextBudget custom, ClientDirectoryPort directory, ExternalContextPort... ports) {
        return new ContextAssemblyService(clock, custom, directory, FakeTransactionQuery.notConfigured(), List.of(ports), snapshots, items, events);
    }

    @Test
    void aRefetchedSourceSupersedesItsOldRowWhichNoLongerCountsAgainstTheBudgetOrGoesBackToTheModel() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        ContextBudget tight = new ContextBudget(Duration.ofDays(90), Duration.ofDays(2), 12, 1_000);
        List<ContextItem> persisted = new ArrayList<>();
        stubFreshSnapshot(persisted);
        Instant mailTime = meeting.scheduledStart().minus(Duration.ofHours(1));
        // First fetch: a message as a 600-character snippet. Second fetch: the same message as its full body, plus another.
        FakeExternalPort first = new FakeExternalPort("search_gmail",
                List.of(new ContextCandidate(SourceKind.GMAIL_THREAD, "msg-1", mailTime, "A".repeat(600))), true);
        FakeExternalPort second = new FakeExternalPort("search_gmail", List.of(
                new ContextCandidate(SourceKind.GMAIL_THREAD, "msg-1", mailTime, "B".repeat(600)),
                new ContextCandidate(SourceKind.GMAIL_THREAD, "msg-2", mailTime.minus(Duration.ofHours(1)), "C".repeat(300))), true);
        ClientAccessGrant grant = new ClientAccessGrant(agentId, clientId);
        ClientDirectoryPort directory = new FakeClientDirectory().seed(clientId, CONTACT, List.of());

        service(tight, directory, first).gatherForTool(grant, meeting, "search_gmail");
        ToolGatherResult refetch = service(tight, directory, second).gatherForTool(grant, meeting, "search_gmail");

        // 600 (old) + 600 (new) would exceed the 1,000-character cap and cut msg-2; with the old row set aside, 900 fits.
        assertThat(refetch.isTruncatedByBudget()).isFalse();
        assertThat(refetch.items()).extracting(ContextItem::sourceRef).containsExactlyInAnyOrder("msg-1", "msg-2");
        assertThat(refetch.items()).extracting(ContextItem::content).noneMatch(content -> content.startsWith("A"));
        // Rows are kept: an earlier answer can still preview exactly what it cited.
        assertThat(persisted).hasSize(3);
        assertThat(persisted).extracting(ContextItem::content).anyMatch(content -> content.startsWith("A"));
    }

    @Test
    void aRefetchThatReturnsTheSameContentAddsNoRowAndHandsBackTheExistingOne() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        List<ContextItem> persisted = new ArrayList<>();
        stubFreshSnapshot(persisted);
        FakeExternalPort gmail = new FakeExternalPort("search_gmail", List.of(new ContextCandidate(
                SourceKind.GMAIL_THREAD, "msg-1", meeting.scheduledStart().minus(Duration.ofHours(1)), "Unchanged body")), true);
        ContextAssemblyService service = service(new FakeClientDirectory().seed(clientId, CONTACT, List.of()), gmail);
        ClientAccessGrant grant = new ClientAccessGrant(agentId, clientId);

        service.gatherForTool(grant, meeting, "search_gmail");
        ToolGatherResult again = service.gatherForTool(grant, meeting, "search_gmail");

        assertThat(persisted).hasSize(1);
        assertThat(again.items()).containsExactly(persisted.get(0));
    }

    @Test
    void aPrepWorkspaceIsMeasuredFromNowSoAMeetingNextToTodayIsInsideTheLookaheadEvenDaysAfterItWasOpened() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        // Opened 10 days ago: its stored start is that moment, which used to anchor the window (and left "tomorrow" 9 days out).
        Meeting workspace = Meeting.openPrep(UUID.randomUUID(), agentId, clientId, "Prep", NOW.minus(Duration.ofDays(10)));
        FakeExternalPort calendar = new FakeExternalPort("search_calendar", List.of(new ContextCandidate(
                SourceKind.CALENDAR_EVENT, "evt-1", NOW.plus(Duration.ofDays(1)), "Portfolio review - Fri 16 Jan 2026, 10:00 UTC.")), true);
        FakeTransactionQuery bank = FakeTransactionQuery.returning(List.of());
        stubFreshSnapshot(new ArrayList<>());
        ContextAssemblyService service = service(new FakeClientDirectory().seed(clientId, CONTACT, List.of()), bank, calendar);
        ClientAccessGrant grant = new ClientAccessGrant(agentId, clientId);

        ToolGatherResult result = service.gatherForTool(grant, workspace, "search_calendar");
        service.gatherForTool(grant, workspace, "search_transactions");

        assertThat(result.items()).extracting(ContextItem::sourceRef).containsExactly("evt-1");
        assertThat(calendar.lastAnchor).as("adapters are asked relative to now").isEqualTo(NOW);
        assertThat(bank.lastSince()).isEqualTo(NOW.minus(budget.lookback()));
    }

    @Test
    void aScheduledMeetingIsStillMeasuredFromItsOwnStart() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        FakeExternalPort calendar = new FakeExternalPort("search_calendar", List.of(), true);
        stubFreshSnapshot(new ArrayList<>());

        service(new FakeClientDirectory().seed(clientId, CONTACT, List.of()), calendar)
                .gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_calendar");

        assertThat(calendar.lastAnchor).isEqualTo(meeting.scheduledStart()).isNotEqualTo(NOW);
    }

    @Test
    void availableToolsOffersTheCrmAndOnlyTheSourcesThatAreConfigured() {
        FakeExternalPort calendar = new FakeExternalPort("search_calendar", List.of(), true);
        FakeExternalPort gmail = new FakeExternalPort("search_gmail", List.of(), false);

        assertThat(service(new FakeClientDirectory(), calendar, gmail).availableTools(UUID.randomUUID()))
                .containsExactly("search_crm", "search_calendar");
    }

    @Test
    void aFailedContactLookupIsReportedUnavailableAndRecordedWithoutItsMessage() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        FakeExternalPort gmail = new FakeExternalPort("search_gmail", List.of(), true);
        stubFreshSnapshot(new ArrayList<>());
        ClientDirectoryPort crmDown = new ClientDirectoryPort() {
            @Override
            public List<ContextCandidate> gather(UUID id) {
                return List.of();
            }

            @Override
            public Optional<ClientContact> contact(UUID id) {
                throw new RuntimeException("client-management unreachable");
            }
        };

        ToolGatherResult result = service(crmDown, gmail)
                .gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_gmail");

        assertThat(result.items()).isEmpty();
        assertThat(result.isUnavailable()).isTrue();
        assertThat(gmail.calls).isZero();
        // The exception message ("client-management unreachable") may carry a URL or an address: only its type is recorded.
        verify(events).record(eq(agentId), eq(meeting.id()), eq(clientId), eq("CONNECTOR_FAILED"),
                eq(CopilotEventOutcome.FAILED), eq("search_gmail: RuntimeException"));
    }

    @Test
    void theTransactionsToolIsOfferedOnlyWhileTheTransactionServiceIsConfigured() {
        assertThat(service(new FakeClientDirectory(), FakeTransactionQuery.notConfigured()).availableTools(UUID.randomUUID()))
                .containsExactly("search_crm");
        assertThat(service(new FakeClientDirectory(), FakeTransactionQuery.returning(List.of())).availableTools(UUID.randomUUID()))
                .containsExactly("search_crm", "search_transactions");
    }

    @Test
    void transactionsSurfaceOncePerRecordPlusOneSummaryBuiltOnlyFromThoseRecords() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        stubFreshSnapshot(new ArrayList<>());
        FakeTransactionQuery bank = FakeTransactionQuery.returning(List.of(
                new TransactionSummary(UUID.randomUUID(), TransactionType.DEPOSIT, new BigDecimal("1000.00"),
                        TransactionStatus.COMPLETED, meeting.scheduledStart().minus(Duration.ofDays(5))),
                new TransactionSummary(UUID.randomUUID(), TransactionType.WITHDRAWAL, new BigDecimal("120.50"),
                        TransactionStatus.COMPLETED, meeting.scheduledStart().minus(Duration.ofDays(4))),
                new TransactionSummary(UUID.randomUUID(), TransactionType.DEPOSIT, new BigDecimal("250.00"),
                        TransactionStatus.PENDING, meeting.scheduledStart().minus(Duration.ofDays(1)))));

        ToolGatherResult result = service(new FakeClientDirectory().seed(clientId, CONTACT, List.of()), bank)
                .gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_transactions");

        assertThat(result.isUnavailable()).isFalse();
        assertThat(result.items()).hasSize(4)
                .allSatisfy(item -> assertThat(item.sourceKind()).isEqualTo(SourceKind.BANK_TRANSACTION_SUMMARY));
        assertThat(result.items()).extracting(ContextItem::content)
                .anySatisfy(content -> assertThat(content).startsWith("Transaction summary since 2025-10-18 (3 recorded")
                        .contains("1 completed deposit(s) totalling 1000.00", "1 completed withdrawal(s) totalling 120.50",
                                "largest completed transaction 1000.00 (deposit)", "1 pending, 0 failed"));
        // The lookback comes from the context budget, not a number buried in an adapter.
        assertThat(bank.lastSince()).isEqualTo(meeting.scheduledStart().minus(budget.lookback()));
    }

    @Test
    void aTransactionServiceThatCannotBeReadIsReportedUnavailableNotEmptyAndTheAuditCarriesNoDetail() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        stubFreshSnapshot(new ArrayList<>());
        FakeTransactionQuery bank = FakeTransactionQuery.failing(new SourceUnavailableException(
                Reason.RATE_LIMITED, "answered 429 for https://bank.test/internal/v1/clients/" + clientId));

        ToolGatherResult result = service(new FakeClientDirectory().seed(clientId, CONTACT, List.of()), bank)
                .gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_transactions");

        assertThat(result.items()).isEmpty();
        assertThat(result.unavailableNote()).isEqualTo("Bank transactions is rate limiting requests right now");
        verify(events).record(eq(agentId), eq(meeting.id()), eq(clientId), eq("CONNECTOR_FAILED"),
                eq(CopilotEventOutcome.FAILED), eq("search_transactions: RATE_LIMITED"));
    }

    @Test
    void askingForTransactionsWhenTheServiceIsNotConfiguredReportsNotConnectedWithoutRecordingAFailure() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        stubFreshSnapshot(new ArrayList<>());

        ToolGatherResult result = service(new FakeClientDirectory().seed(clientId, CONTACT, List.of()), FakeTransactionQuery.notConfigured())
                .gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_transactions");

        assertThat(result.unavailableNote()).isEqualTo("Bank transactions is not connected");
        verify(events, never()).record(any(), any(), any(), eq("CONNECTOR_FAILED"), any(), any());
    }
}
