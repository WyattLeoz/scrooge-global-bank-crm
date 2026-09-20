package com.scrooge.crm.meetingcopilot.domain.access;

import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Enforces invariant 1: no client data is read - not even to build a context
 * snapshot - before this check passes.
 *
 * <p>A Spring {@code @Service} since Phase 4, which adds the first
 * {@link AgentClientAccessPort} bean ({@code InMemoryAgentClientAccessAdapter})
 * for Spring to satisfy the constructor with.
 */
@Service
public class AgentClientAccessService {

    private final AgentClientAccessPort accessPort;

    public AgentClientAccessService(AgentClientAccessPort accessPort) {
        this.accessPort = Objects.requireNonNull(accessPort, "accessPort");
    }

    /**
     * Confirms the Agent is currently assigned the client, or throws.
     *
     * @throws AccessDeniedException if the Agent is not assigned this client
     */
    public ClientAccessGrant authorize(UUID agentId, UUID clientId) {
        if (!accessPort.isAssigned(agentId, clientId)) {
            throw new AccessDeniedException(agentId, clientId);
        }
        return new ClientAccessGrant(agentId, clientId);
    }
}
