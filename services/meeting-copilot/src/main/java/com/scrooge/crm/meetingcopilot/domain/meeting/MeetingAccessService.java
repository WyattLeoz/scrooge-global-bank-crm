package com.scrooge.crm.meetingcopilot.domain.meeting;

import com.scrooge.crm.meetingcopilot.domain.access.AgentClientAccessService;
import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The one place the API layer resolves "which meeting, and is this agent
 * allowed to see it" - composes {@link MeetingRepository} and
 * {@link AgentClientAccessService} so no controller depends on a repository
 * directly (ArchUnit-enforced: {@code api} may depend on {@code domain}
 * services, never a repository).
 */
@Service
public class MeetingAccessService {

    private final MeetingRepository meetings;
    private final AgentClientAccessService accessControl;

    public MeetingAccessService(MeetingRepository meetings, AgentClientAccessService accessControl) {
        this.meetings = Objects.requireNonNull(meetings, "meetings");
        this.accessControl = Objects.requireNonNull(accessControl, "accessControl");
    }

    /**
     * Resolves {@code meetingId} and confirms {@code agentId} is authorized
     * for its client - invariant 1, applied once for every controller.
     *
     * @throws MeetingNotFoundException if no meeting has this ID
     * @throws com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException if the agent is not assigned this client
     */
    public AuthorizedMeeting authorize(UUID agentId, UUID meetingId) {
        Meeting meeting = meetings.findById(meetingId).orElseThrow(() -> new MeetingNotFoundException(meetingId));
        ClientAccessGrant grant = accessControl.authorize(agentId, meeting.clientId());
        return new AuthorizedMeeting(grant, meeting);
    }

    /** Upcoming meetings for one agent, earliest first - scoped by construction, no separate check needed. */
    public List<Meeting> upcomingFor(UUID agentId, Instant after) {
        return meetings.findByAgentIdAndScheduledStartAfterOrderByScheduledStartAsc(agentId, after);
    }

    public record AuthorizedMeeting(ClientAccessGrant grant, Meeting meeting) {
    }
}
