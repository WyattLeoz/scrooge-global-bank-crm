package com.scrooge.crm.clientrequest.domain;

import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryService;

/** @param proposedFrom what AI proposed the case from, when the agent opened a proposal; null for a case entered by hand */
public record CreateCaseCommand(RequestCategory category, String clientName, String clientRef, String details,
                                ClientMemoryService.Source proposedFrom) {

    public CreateCaseCommand(RequestCategory category, String clientName, String clientRef, String details) {
        this(category, clientName, clientRef, details, null);
    }
}
