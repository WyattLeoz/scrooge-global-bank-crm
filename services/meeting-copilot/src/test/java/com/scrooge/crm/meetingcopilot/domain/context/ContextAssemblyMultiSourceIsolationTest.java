package com.scrooge.crm.meetingcopilot.domain.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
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
 * Phase 9: two {@link ExternalContextPort} beans now run side by side
 * (Google Calendar live, Gmail stubbed). One failing must not lose the
 * other's candidates or stop the snapshot - each is wrapped in its own
 * {@code gatherSafely} call, reusing Phase 8's degradation path rather than
 * a second mechanism.
 */
class ContextAssemblyMultiSourceIsolationTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ContextBudget budget = new ContextBudget(Duration.ofDays(90), Duration.ofDays(2), 12, 6_000);
    private final MeetingContextSnapshotRepository snapshots = mock(MeetingContextSnapshotRepository.class);
    private final ContextItemRepository items = mock(ContextItemRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    @Test
    void oneExternalSourceThrowingDoesNotLoseTheOthersCandidates() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = Meeting.schedule(UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);

        ContextCandidate gmailThread = new ContextCandidate(
                SourceKind.GMAIL_THREAD, "gmail-1", meeting.scheduledStart().minus(Duration.ofDays(1)), "Client email thread.");

        ExternalContextPort calendarPortThatFails = (clientId1, meetingStart) -> {
            throw new RuntimeException("Google Calendar unreachable");
        };
        ExternalContextPort gmailPortThatSucceeds = (clientId1, meetingStart) -> List.of(gmailThread);

        when(snapshots.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ContextAssemblyService service = new ContextAssemblyService(
                clock, budget, c -> List.of(), (c, since) -> List.of(),
                List.of(calendarPortThatFails, gmailPortThatSucceeds), snapshots, items, events);

        MeetingContextSnapshot snapshot = service.assemble(new ClientAccessGrant(agentId, clientId), meeting);

        assertThat(snapshot.itemCount()).isEqualTo(1);
        verify(events, times(1)).record(
                eq(agentId), eq(meeting.id()), eq(clientId), eq("CONNECTOR_FAILED"), eq(CopilotEventOutcome.FAILED), any());
        verify(events).record(eq(agentId), eq(meeting.id()), eq(clientId), eq("SNAPSHOT_BUILT"), eq(CopilotEventOutcome.SUCCEEDED), eq(null));
    }
}
