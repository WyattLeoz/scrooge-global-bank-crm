package com.scrooge.crm.clientrequest.domain;

public class CaseAccessDeniedException extends RuntimeException {

    public CaseAccessDeniedException(String agentId, String clientRef) {
        super("Agent " + agentId + " may not act for client " + clientRef);
    }
}