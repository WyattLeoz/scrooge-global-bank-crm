package com.scrooge.crm.meetingcopilot.domain.access;

import java.util.Objects;
import java.util.UUID;

/**
 * Evidence that {@link AgentClientAccessService#authorize} confirmed
 * {@code agentId} is assigned {@code clientId}.
 *
 * <p>Phase 4's {@code ContextAssemblyService} will require one of these as a
 * parameter, so building a snapshot without first calling
 * {@code authorize(...)} means fabricating a grant by hand - a visible,
 * deliberate act in review, not a check a future caller could silently skip.
 * This is a documented convention, not a Java access restriction: a record's
 * canonical constructor cannot be more restrictive than the record itself,
 * so this stays a plain public record like {@code CorrelationId} in
 * user-management.
 */
public record ClientAccessGrant(UUID agentId, UUID clientId) {

    public ClientAccessGrant {
        Objects.requireNonNull(agentId, "agentId");
        Objects.requireNonNull(clientId, "clientId");
    }
}
