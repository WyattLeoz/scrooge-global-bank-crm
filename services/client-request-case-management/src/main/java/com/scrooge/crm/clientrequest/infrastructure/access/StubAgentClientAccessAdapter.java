package com.scrooge.crm.clientrequest.infrastructure.access;

import com.scrooge.crm.clientrequest.domain.AgentClientAccessPort;
import org.springframework.stereotype.Component;

/**
 * Stand-in until Client Management exposes an agent-to-client assignment check; it allows every agent.
 * Replace this adapter, not the port, when the real check exists, and make it fail closed.
 */
@Component
public class StubAgentClientAccessAdapter implements AgentClientAccessPort {

    @Override
    public boolean mayActFor(String agentId, String clientRef) {
        return true;
    }
}