package com.scrooge.crm.meetingcopilot.domain.access;

import java.util.UUID;

/**
 * Whether an Agent is currently assigned to a client.
 *
 * <p>No implementation of this exists in this repository yet: that
 * assignment data belongs to Client Service ({@code microservice/client-mgmt}),
 * which is not yet built. User-management deliberately does not hold it -
 * see its {@code ClientTransitionPort}, whose Javadoc states an
 * implementation "must never return client identities or business data."
 * Until Client Service exists, a stub adapter stands behind this port; the
 * real adapter is a Phase 9-style swap that changes only the implementation.
 */
public interface AgentClientAccessPort {

    boolean isAssigned(UUID agentId, UUID clientId);
}
