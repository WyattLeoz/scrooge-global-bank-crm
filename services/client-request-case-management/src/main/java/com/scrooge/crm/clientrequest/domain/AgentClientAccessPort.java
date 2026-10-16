package com.scrooge.crm.clientrequest.domain;

/** Whether an agent is assigned to a client. Owned by Client Management; stubbed until that check exists. */
public interface AgentClientAccessPort {

    boolean mayActFor(String agentId, String clientRef);
}