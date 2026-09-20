package com.scrooge.crm.meetingcopilot.domain.access;

import java.util.Objects;
import java.util.UUID;

/**
 * Enforces invariant 1: no client data is read - not even to build a context
 * snapshot - before this check passes.
 *
 * <p>Not yet a Spring {@code @Service}: nothing autowires it into an
 * application context this phase, and no {@link AgentClientAccessPort} bean
 * exists for Spring to satisfy until Phase 4 adds one. Annotating it now
 * would break every existing {@code @SpringBootTest}'s context startup for
 * no benefit.
 */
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
