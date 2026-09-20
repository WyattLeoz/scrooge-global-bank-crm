package com.scrooge.crm.meetingcopilot.domain.access;

import java.util.UUID;

/** Thrown when an Agent is not currently assigned the client they asked about. */
public class AccessDeniedException extends RuntimeException {

    private final UUID agentId;
    private final UUID clientId;

    public AccessDeniedException(UUID agentId, UUID clientId) {
        super("agent " + agentId + " is not authorized for client " + clientId);
        this.agentId = agentId;
        this.clientId = clientId;
    }

    public UUID agentId() {
        return agentId;
    }

    public UUID clientId() {
        return clientId;
    }
}
