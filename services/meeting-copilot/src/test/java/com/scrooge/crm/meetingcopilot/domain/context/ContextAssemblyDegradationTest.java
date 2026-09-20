package com.scrooge.crm.meetingcopilot.domain.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Invariant 5, forced: a throwing connector must not fail the whole
 * snapshot. The Phase 8 exit criterion for {@link ContextAssemblyService}.
 */
class ContextAssemblyDegradationTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ContextBudget budget = new ContextBudget(Duration.ofDays(90), Duration.ofDays(2), 12, 6_000);
    private final MeetingContextSnapshotRepository snapshots = mock(MeetingContextSnapshotRepository.class);
    private final ContextItemRepository items = mock(ContextItemRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    @Test
    void aThrowingExternalConnectorStillYieldsASnapshotFromTheSurvivingSources() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = Meeting.schedule(UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);

        ContextCandidate crmNote = new ContextCandidate(
                SourceKind.CRM_NOTE, "note-1", meeting.scheduledStart().minus(Duration.ofDays(1)), "Client note.");

        when(snapshots.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ContextAssemblyService service = new ContextAssemblyService(
                clock, budget,
                clientId1 -> List.of(crmNote),
                (clientId2, since) -> List.of(),
                List.of((clientId3, meetingStart) -> {
                    throw new RuntimeException("Gmail connector unreachable");
                }),
                snapshots, items, events);

        MeetingContextSnapshot snapshot = service.assemble(new ClientAccessGrant(agentId, clientId), meeting);

        assertThat(snapshot.itemCount()).isEqualTo(1);
        verify(events).record(eq(agentId), eq(meeting.id()), eq(clientId), eq("CONNECTOR_FAILED"), eq(CopilotEventOutcome.FAILED), any());
        verify(events).record(eq(agentId), eq(meeting.id()), eq(clientId), eq("SNAPSHOT_BUILT"), eq(CopilotEventOutcome.SUCCEEDED), eq(null));
    }
}
