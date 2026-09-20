package com.scrooge.crm.meetingcopilot.domain.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionDirection;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Uses a fixed {@link Clock} and inline lambda ports - the three gathering
 * ports are single-method interfaces, so a fake is one line each - and
 * Mockito for the two Spring Data repositories, matching
 * {@code LogoutServiceTest}'s {@code mock(X.class)} style in user-management.
 */
class ContextAssemblyServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ContextBudget budget = new ContextBudget(Duration.ofDays(90), Duration.ofDays(2), 12, 6_000);
    private final MeetingContextSnapshotRepository snapshots = mock(MeetingContextSnapshotRepository.class);
    private final ContextItemRepository items = mock(ContextItemRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    private static Meeting meeting(UUID agentId, UUID clientId) {
        return Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600),
                MeetingOrigin.CRM, null, NOW);
    }

    @Test
    void assembleNeverPersistsMoreItemsThanWereGathered() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);

        List<ContextCandidate> manyCrmNotes = IntStream.range(0, 20)
                .mapToObj(i -> new ContextCandidate(
                        SourceKind.CRM_NOTE, "note-" + i, meeting.scheduledStart().minus(Duration.ofHours(i)), "Note " + i))
                .toList();

        when(snapshots.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ContextAssemblyService service = new ContextAssemblyService(
                clock, budget,
                clientId1 -> manyCrmNotes,
                (clientId2, since) -> List.of(),
                List.of((clientId3, meetingStart) -> List.of()),
                snapshots, items, events);

        MeetingContextSnapshot snapshot = service.assemble(new ClientAccessGrant(agentId, clientId), meeting);

        assertThat(snapshot.itemCount()).isEqualTo(budget.maxItems());
        assertThat(snapshot.itemCount()).isLessThan(manyCrmNotes.size());
    }

    @Test
    void assembleRejectsAGrantIssuedForADifferentClient() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        UUID otherClientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);

        ContextAssemblyService service = new ContextAssemblyService(
                clock, budget, c -> List.of(), (c, since) -> List.of(), List.of((c, start) -> List.of()), snapshots, items, events);

        assertThatThrownBy(() -> service.assemble(new ClientAccessGrant(agentId, otherClientId), meeting))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void assembleGathersTransactionsAndExternalContextAlongsideCrmContext() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);

        TransactionSummary transfer = new TransactionSummary(
                UUID.randomUUID(), TransactionDirection.DEBIT, new BigDecimal("15000.00"), "SGD",
                meeting.scheduledStart().minus(Duration.ofDays(1)), "Large outbound transfer");
        ContextCandidate calendarEvent = new ContextCandidate(
                SourceKind.CALENDAR_EVENT, "evt-1", meeting.scheduledStart(), "Upcoming meeting confirmed");

        when(snapshots.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ContextAssemblyService service = new ContextAssemblyService(
                clock, budget,
                c -> List.of(),
                (c, since) -> List.of(transfer),
                List.of((c, start) -> List.of(calendarEvent)),
                snapshots, items, events);

        MeetingContextSnapshot snapshot = service.assemble(new ClientAccessGrant(agentId, clientId), meeting);

        assertThat(snapshot.itemCount()).isEqualTo(2);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ContextItem>> captor = ArgumentCaptor.forClass(List.class);
        verify(items).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(ContextItem::sourceKind)
                .containsExactlyInAnyOrder(SourceKind.BANK_TRANSACTION_SUMMARY, SourceKind.CALENDAR_EVENT);
    }
}
