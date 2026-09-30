package com.scrooge.crm.meetingcopilot.domain.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionDirection;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary;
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
 * Uses a fixed {@link Clock}, inline lambda ports for the two single-method
 * interfaces ({@link ClientDirectoryPort}, {@code TransactionQueryPort}), a
 * tiny {@link FakeExternalPort} record for {@link ExternalContextPort} (two
 * abstract methods, so no longer a lambda target once {@code toolName()} was
 * added), and Mockito for the two Spring Data repositories.
 */
class ContextAssemblyServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ContextBudget budget = new ContextBudget(Duration.ofDays(90), Duration.ofDays(2), 12, 6_000);
    private final MeetingContextSnapshotRepository snapshots = mock(MeetingContextSnapshotRepository.class);
    private final ContextItemRepository items = mock(ContextItemRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    private record FakeExternalPort(String toolName, List<ContextCandidate> result) implements ExternalContextPort {
        @Override
        public List<ContextCandidate> gather(UUID clientId, Instant meetingStart) {
            return result;
        }
    }

    private static Meeting meeting(UUID agentId, UUID clientId) {
        return Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600),
                MeetingOrigin.CRM, null, NOW);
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

        ContextAssemblyService service = new ContextAssemblyService(
                clock, budget, clientId1 -> manyCrmNotes, (clientId2, since) -> List.of(), List.of(), snapshots, items, events);

        List<ContextItem> surfaced = service.gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_crm");

        assertThat(surfaced).hasSize(budget.maxItems());
        assertThat(surfaced.size()).isLessThan(manyCrmNotes.size());
    }

    @Test
    void gatherForToolRejectsAGrantIssuedForADifferentClient() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        UUID otherClientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);

        ContextAssemblyService service = new ContextAssemblyService(
                clock, budget, c -> List.of(), (c, since) -> List.of(), List.of(), snapshots, items, events);

        assertThatThrownBy(() -> service.gatherForTool(new ClientAccessGrant(agentId, otherClientId), meeting, "search_crm"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void gatherForToolAccumulatesAcrossCallsIntoOneRunningSnapshot() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);

        TransactionSummary transfer = new TransactionSummary(
                UUID.randomUUID(), TransactionDirection.DEBIT, new BigDecimal("15000.00"), "SGD",
                meeting.scheduledStart().minus(Duration.ofDays(1)), "Large outbound transfer");
        ContextCandidate calendarEvent = new ContextCandidate(
                SourceKind.CALENDAR_EVENT, "evt-1", meeting.scheduledStart(), "Upcoming meeting confirmed");
        ExternalContextPort calendarPort = new FakeExternalPort("search_calendar", List.of(calendarEvent));

        List<ContextItem> persisted = new ArrayList<>();
        stubFreshSnapshot(persisted);

        ContextAssemblyService service = new ContextAssemblyService(
                clock, budget, c -> List.of(), (c, since) -> List.of(transfer), List.of(calendarPort), snapshots, items, events);

        service.gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_transactions");
        service.gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_calendar");

        assertThat(persisted).extracting(ContextItem::sourceKind)
                .containsExactlyInAnyOrder(SourceKind.BANK_TRANSACTION_SUMMARY, SourceKind.CALENDAR_EVENT);
    }
}
