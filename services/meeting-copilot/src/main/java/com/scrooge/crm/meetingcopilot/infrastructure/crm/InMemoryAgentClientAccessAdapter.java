package com.scrooge.crm.meetingcopilot.infrastructure.crm;

import com.scrooge.crm.meetingcopilot.domain.access.AgentClientAccessPort;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingRepository;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Stands in for Client Service (not yet built - see {@link AgentClientAccessPort}'s
 * Javadoc) until that service ships. An Agent is treated as assigned to a
 * client if any {@code Meeting} row already links them.
 *
 * <p>ponytail: an agent could in principle self-grant access by having any
 * meeting row created for the pair, without independent verification of the
 * real relationship. Acceptable for the MVP demo, where meetings are seeded
 * rather than agent-created through an open endpoint; the ceiling is real
 * assignment data from Client Service, which is the documented swap behind
 * {@link AgentClientAccessPort}.
 */
@Component
public class InMemoryAgentClientAccessAdapter implements AgentClientAccessPort {

    private final MeetingRepository meetings;

    public InMemoryAgentClientAccessAdapter(MeetingRepository meetings) {
        this.meetings = meetings;
    }

    @Override
    public boolean isAssigned(UUID agentId, UUID clientId) {
        return !meetings.findByAgentIdAndClientId(agentId, clientId).isEmpty();
    }
}
