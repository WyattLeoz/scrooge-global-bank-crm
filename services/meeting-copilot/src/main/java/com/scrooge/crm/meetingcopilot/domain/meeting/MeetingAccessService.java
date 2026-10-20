package com.scrooge.crm.meetingcopilot.domain.meeting;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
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

    private com.scrooge.crm.meetingcopilot.domain.access.StaffReadScope staffReads = com.scrooge.crm.meetingcopilot.domain.access.StaffReadScope.NONE;

    @org.springframework.beans.factory.annotation.Autowired
    public void configureStaffReads(com.scrooge.crm.meetingcopilot.domain.access.StaffReadScope scope) { this.staffReads = scope; }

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
     * @throws AccessDeniedException if the meeting is not this agent's, or the agent is not assigned this client
     */
    public AuthorizedMeeting authorize(UUID agentId, UUID meetingId) {
        Meeting meeting = meetings.findById(meetingId).orElseThrow(() -> new MeetingNotFoundException(meetingId));
        if (staffReads.isAdministrator()) {
            if (!staffReads.canReadClient(meeting.clientId().toString())) throw new AccessDeniedException(agentId, meeting.clientId());
            return new AuthorizedMeeting(new ClientAccessGrant(agentId, meeting.clientId()), meeting);
        }
        // A meeting - and the chats, documents and prep notes under it - belongs to the Agent it was made for. Two
        // Agents can be assigned the same client (a reassignment, a cover), and that must not open each other's
        // conversations; the client check below is about the client, this one is about the meeting.
        if (!meeting.agentId().equals(agentId)) {
            throw new AccessDeniedException(agentId, meeting.clientId());
        }
        ClientAccessGrant grant = accessControl.authorize(agentId, meeting.clientId());
        return new AuthorizedMeeting(grant, meeting);
    }

    /**
     * Upcoming meetings for one agent (earliest first), then their prep
     * workspaces - scoped by construction, no separate check needed.
     */
    public List<Meeting> upcomingFor(UUID agentId, Instant after) {
        if (staffReads.isAdministrator()) {
            var ids = staffReads.clientIds().stream().map(UUID::fromString).toList();
            return ids.isEmpty() ? List.of() : meetings.findUpcomingOrPrepByClientIds(ids, after);
        }
        return meetings.findUpcomingOrPrepByAgentId(agentId, after);
    }

    public record AuthorizedMeeting(ClientAccessGrant grant, Meeting meeting) {
    }
}
