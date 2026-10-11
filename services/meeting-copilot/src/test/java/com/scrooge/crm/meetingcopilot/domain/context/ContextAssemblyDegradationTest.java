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
 * Invariant 5 (forced): a throwing connector must not fail the whole tool
 * call - {@link ContextAssemblyService#gatherForTool} degrades to an empty
 * result and a recorded event instead of propagating.
 */
class ContextAssemblyDegradationTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ContextBudget budget = new ContextBudget(Duration.ofDays(90), Duration.ofDays(2), 12, 6_000);
    private final MeetingContextSnapshotRepository snapshots = mock(MeetingContextSnapshotRepository.class);
    private final ContextItemRepository items = mock(ContextItemRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    @Test
    void aThrowingExternalConnectorDegradesToAnEmptyResultInsteadOfPropagating() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = Meeting.schedule(UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);

        when(snapshots.findFirstByMeetingIdOrderByBuiltAtDesc(any())).thenReturn(Optional.empty());
        when(snapshots.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(items.findBySnapshotIdOrderByOrdinalAsc(any())).thenReturn(List.of());
        when(items.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ExternalContextPort throwingGmail = new ExternalContextPort() {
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

        // The client needs a registered email, or the connector is (correctly) never reached.
        FakeClientDirectory directory = new FakeClientDirectory()
                .seed(clientId, new ClientContact("Amelia Tan", "amelia.tan@example.test"), List.of());
        ContextAssemblyService service = new ContextAssemblyService(
                clock, budget, directory, FakeTransactionQuery.notConfigured(), List.of(throwingGmail), snapshots, items, events);

        ToolGatherResult result = service.gatherForTool(new ClientAccessGrant(agentId, clientId), meeting, "search_gmail");

        // A failing source reads as unavailable - not as "no emails" - so the model is told it could not look.
        assertThat(result.items()).isEmpty();
        assertThat(result.unavailableNote()).isEqualTo("Gmail could not be read right now");
        // Only the failure's type is recorded: "Gmail connector unreachable" could just as well have been a URL with an address in it.
        verify(events).record(eq(agentId), eq(meeting.id()), eq(clientId), eq("CONNECTOR_FAILED"),
                eq(CopilotEventOutcome.FAILED), eq("search_gmail: RuntimeException"));
    }
}
