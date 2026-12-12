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
import com.scrooge.crm.meetingcopilot.support.FakeClientDirectory;
import com.scrooge.crm.meetingcopilot.support.FakeTransactionQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Two {@link ExternalContextPort} beans can share one {@code toolName()}
 * (the service groups ports by it). One throwing must not lose the other's
 * candidates - each is wrapped in its own {@code gatherSafely} call.
 */
class ContextAssemblyMultiSourceIsolationTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ContextBudget budget = new ContextBudget(Duration.ofDays(90), Duration.ofDays(2), 12, 6_000);
    private final MeetingContextSnapshotRepository snapshots = mock(MeetingContextSnapshotRepository.class);
    private final ContextItemRepository items = mock(ContextItemRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    @Test
    void oneExternalSourceThrowingDoesNotLoseAnotherPortSharingTheSameToolName() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = Meeting.schedule(UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);

        ContextCandidate gmailThread = new ContextCandidate(
                SourceKind.GMAIL_THREAD, "gmail-1", meeting.scheduledStart().minus(Duration.ofDays(1)), "Client email thread.");

        ExternalContextPort failingPort = new ExternalContextPort() {
            @Override
            public List<ContextCandidate> gather(UUID agentId, UUID clientId, String clientEmail, Instant meetingStart) {
                throw new RuntimeException("Gmail connector unreachable");
            }

            @Override
            public String toolName() {
                return "search_gmail";
            }

            @Override
            public boolean isAvailable(UUID agentId) {
                return true;
            }
        };
        ExternalContextPort succeedingPort = new ExternalContextPort() {
            @Override
            public List<ContextCandidate> gather(UUID agentId, UUID clientId, String clientEmail, Instant meetingStart) {
                return List.of(gmailThread);
            }

            @Override
            public String toolName() {
                return "search_gmail";
            }

            @Override
            public boolean isAvailable(UUID agentId) {
                return true;
            }
        };

        when(snapshots.findFirstByMeetingIdOrderByBuiltAtDesc(any())).thenReturn(Optional.empty());
        when(snapshots.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(items.findBySnapshotIdOrderByOrdinalAsc(any())).thenReturn(List.of());
        when(items.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        FakeClientDirectory directory = new FakeClientDirectory()
                .seed(clientId, new ClientContact("Amelia Tan", "amelia.tan@example.test"), List.of());
        ContextAssemblyService service = new ContextAssemblyService(
                clock, budget, directory, FakeTransactionQuery.notConfigured(), List.of(failingPort, succeedingPort), snapshots, items, events);

        ToolGatherResult result = service.gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_gmail");

        // Partial success is success: the surviving port's thread is returned and the source is not reported unavailable.
        assertThat(result.isUnavailable()).isFalse();
        assertThat(result.items()).hasSize(1);
        verify(events, times(1)).record(
                eq(agentId), eq(meeting.id()), eq(clientId), eq("CONNECTOR_FAILED"), eq(CopilotEventOutcome.FAILED), any());
    }
}
