package com.scrooge.crm.meetingcopilot.domain.meeting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.access.AgentClientAccessService;
import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Invariant 1 for a meeting: the Agent must be assigned the client <em>and</em> the meeting must be theirs. Both
 * boundaries are mocks - the repository and the access service - so this proves the order and the rule, not the
 * lookups behind them.
 */
class MeetingAccessServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID CLIENT = UUID.randomUUID();

    private final MeetingRepository meetings = mock(MeetingRepository.class);
    private final AgentClientAccessService accessControl = mock(AgentClientAccessService.class);
    private final MeetingAccessService service = new MeetingAccessService(meetings, accessControl);

    private Meeting meetingOf(UUID agentId) {
        Meeting meeting = Meeting.schedule(UUID.randomUUID(), agentId, CLIENT, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);
        when(meetings.findById(meeting.id())).thenReturn(Optional.of(meeting));
        return meeting;
    }

    @Test
    void administratorReadsAcrossOwnersOnlyWhenClientManagementConfirmsVisibility() {
        var scope = mock(com.scrooge.crm.meetingcopilot.domain.access.StaffReadScope.class);
        service.configureStaffReads(scope);
        when(scope.isAdministrator()).thenReturn(true);
        when(scope.canReadClient(CLIENT.toString())).thenReturn(true);
        Meeting meeting = meetingOf(OWNER);
        UUID admin = UUID.randomUUID();
        assertThat(service.authorize(admin, meeting.id()).meeting()).isSameAs(meeting);
        when(scope.canReadClient(CLIENT.toString())).thenReturn(false);
        assertThatThrownBy(() -> service.authorize(admin, meeting.id())).isInstanceOf(AccessDeniedException.class);
        verify(accessControl, never()).authorize(any(), any());
    }

    @Test
    void administratorListUsesOnlyTheClientIdsAllowedByClientManagement() {
        var scope = mock(com.scrooge.crm.meetingcopilot.domain.access.StaffReadScope.class);
        service.configureStaffReads(scope);
        when(scope.isAdministrator()).thenReturn(true);
        when(scope.clientIds()).thenReturn(java.util.Set.of(CLIENT.toString()));
        when(meetings.findUpcomingOrPrepByClientIds(java.util.List.of(CLIENT), NOW)).thenReturn(java.util.List.of());
        assertThat(service.upcomingFor(UUID.randomUUID(), NOW)).isEmpty();
        verify(meetings).findUpcomingOrPrepByClientIds(java.util.List.of(CLIENT), NOW);
        when(scope.clientIds()).thenReturn(java.util.Set.of());
        assertThat(service.upcomingFor(UUID.randomUUID(), NOW)).isEmpty();
    }

    @Test
    void theMeetingsOwnAgentAssignedTheClientIsAuthorized() {
        Meeting meeting = meetingOf(OWNER);
        ClientAccessGrant grant = new ClientAccessGrant(OWNER, CLIENT);
        when(accessControl.authorize(OWNER, CLIENT)).thenReturn(grant);

        MeetingAccessService.AuthorizedMeeting authorized = service.authorize(OWNER, meeting.id());

        assertThat(authorized.meeting()).isSameAs(meeting);
        assertThat(authorized.grant()).isSameAs(grant);
    }

    @Test
    void anotherAgentAssignedTheSameClientIsStillDeniedBecauseTheMeetingIsNotTheirs() {
        UUID cover = UUID.randomUUID();
        Meeting meeting = meetingOf(OWNER);
        // The client check alone would let the covering Agent in: they ARE assigned this client.
        when(accessControl.authorize(cover, CLIENT)).thenReturn(new ClientAccessGrant(cover, CLIENT));

        assertThatThrownBy(() -> service.authorize(cover, meeting.id())).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void theOwnerIsDeniedWhenTheyAreNoLongerAssignedTheClient() {
        Meeting meeting = meetingOf(OWNER);
        when(accessControl.authorize(OWNER, CLIENT)).thenThrow(new AccessDeniedException(OWNER, CLIENT));

        assertThatThrownBy(() -> service.authorize(OWNER, meeting.id())).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void anUnknownMeetingIsNotFoundBeforeAnyAccessCheck() {
        UUID unknown = UUID.randomUUID();
        when(meetings.findById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.authorize(OWNER, unknown)).isInstanceOf(MeetingNotFoundException.class);
        verify(accessControl, never()).authorize(any(), any());
    }

    @Test
    void aNonOwnerIsDeniedWithoutTheClientAccessServiceBeingAsked() {
        Meeting meeting = meetingOf(OWNER);

        assertThatThrownBy(() -> service.authorize(UUID.randomUUID(), meeting.id())).isInstanceOf(AccessDeniedException.class);
        verify(accessControl, never()).authorize(any(), any());
    }
}
