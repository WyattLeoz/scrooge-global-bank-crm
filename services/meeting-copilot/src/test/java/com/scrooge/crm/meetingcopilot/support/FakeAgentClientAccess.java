package com.scrooge.crm.meetingcopilot.support;

import com.scrooge.crm.meetingcopilot.domain.access.AgentClientAccessPort;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * A FAKE {@link AgentClientAccessPort}: an Agent is assigned exactly the
 * clients a test assigns them. It stands in for client-management's ownership
 * check so tests can prove the copilot's allow and deny behaviour; whether
 * client-management really answers that way is {@code RestAgentClientAccessAdapterTest}'s
 * job. Test sources only.
 */
@Component
@Primary
public class FakeAgentClientAccess implements AgentClientAccessPort {

    private final Set<String> assignments = ConcurrentHashMap.newKeySet();

    public FakeAgentClientAccess assign(UUID agentId, UUID clientId) {
        assignments.add(agentId + "/" + clientId);
        return this;
    }

    @Override
    public boolean isAssigned(UUID agentId, UUID clientId) {
        return assignments.contains(agentId + "/" + clientId);
    }
}
