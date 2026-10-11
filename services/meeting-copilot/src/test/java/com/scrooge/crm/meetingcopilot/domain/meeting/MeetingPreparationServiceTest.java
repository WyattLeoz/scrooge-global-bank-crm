package com.scrooge.crm.meetingcopilot.domain.meeting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.access.AgentClientAccessService;
import com.scrooge.crm.meetingcopilot.domain.context.ClientContact;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingPreparationService.PrepWorkspace;
import com.scrooge.crm.meetingcopilot.support.FakeAgentClientAccess;
import com.scrooge.crm.meetingcopilot.support.FakeClientDirectory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Opening a prep workspace: allow and deny for invariant 1, idempotence, and
 * that nothing is stored or looked up for a client the Agent does not have.
 */
class MeetingPreparationServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-05T01:00:00Z");
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID CLIENT_ID = UUID.randomUUID();

    private final MeetingRepository meetings = mock(MeetingRepository.class);
    private final FakeAgentClientAccess access = new FakeAgentClientAccess();
    private final FakeClientDirectory directory = new FakeClientDirectory();
    private final MeetingPreparationService service = new MeetingPreparationService(
            Clock.fixed(NOW, ZoneOffset.UTC), meetings, new AgentClientAccessService(access), directory);

    @Test
    void anAssignedAgentGetsANewPrepWorkspaceTitledWithTheClientsName() {
        access.assign(AGENT_ID, CLIENT_ID);
        directory.seed(CLIENT_ID, new ClientContact("Amelia Tan", "amelia.tan@example.test"), List.of());
        when(meetings.findByAgentIdAndClientIdAndPrepOnlyTrue(AGENT_ID, CLIENT_ID)).thenReturn(Optional.empty());
        when(meetings.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        PrepWorkspace workspace = service.start(AGENT_ID, CLIENT_ID);

        assertThat(workspace.created()).isTrue();
        Meeting meeting = workspace.meeting();
        assertThat(meeting.title()).isEqualTo("Meeting prep - Amelia Tan");
        assertThat(meeting.agentId()).isEqualTo(AGENT_ID);
        assertThat(meeting.clientId()).isEqualTo(CLIENT_ID);
        assertThat(meeting.isPrepOnly()).isTrue();
        assertThat(meeting.origin()).isEqualTo(MeetingOrigin.CRM);
        // Relevance is anchored on when prep began; the end is only a placeholder after it.
        assertThat(meeting.scheduledStart()).isEqualTo(NOW);
        assertThat(meeting.scheduledEnd()).isEqualTo(NOW.plus(Duration.ofHours(1)));
        verify(meetings).save(meeting);
    }

    @Test
    void startingPrepTwiceReturnsTheWorkspaceThatAlreadyExists() {
        access.assign(AGENT_ID, CLIENT_ID);
        Meeting existing = Meeting.openPrep(UUID.randomUUID(), AGENT_ID, CLIENT_ID, "Meeting prep - Amelia Tan", NOW.minusSeconds(60));
        when(meetings.findByAgentIdAndClientIdAndPrepOnlyTrue(AGENT_ID, CLIENT_ID)).thenReturn(Optional.of(existing));

        PrepWorkspace workspace = service.start(AGENT_ID, CLIENT_ID);

        assertThat(workspace.created()).isFalse();
        assertThat(workspace.meeting()).isSameAs(existing);
        verify(meetings, never()).save(any());
    }

    @Test
    void anAgentWhoIsNotAssignedTheClientIsDeniedAndNothingIsLookedUpOrStored() {
        // Assigned to a different client only.
        access.assign(AGENT_ID, UUID.randomUUID());

        assertThatThrownBy(() -> service.start(AGENT_ID, CLIENT_ID)).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(meetings);
    }

    @Test
    void anotherAgentsAssignmentDoesNotCarryOver() {
        access.assign(UUID.randomUUID(), CLIENT_ID);

        assertThatThrownBy(() -> service.start(AGENT_ID, CLIENT_ID)).isInstanceOf(AccessDeniedException.class);
        verify(meetings, never()).save(any());
    }

    @Test
    void aWorkspaceGetsAGenericTitleWhenTheCrmHasNoNameForTheClient() {
        access.assign(AGENT_ID, CLIENT_ID);
        when(meetings.findByAgentIdAndClientIdAndPrepOnlyTrue(AGENT_ID, CLIENT_ID)).thenReturn(Optional.empty());
        when(meetings.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service.start(AGENT_ID, CLIENT_ID).meeting().title()).isEqualTo("Meeting prep");
    }
}
