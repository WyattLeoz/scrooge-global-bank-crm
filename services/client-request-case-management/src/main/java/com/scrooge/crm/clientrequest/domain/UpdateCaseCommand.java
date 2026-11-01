package com.scrooge.crm.clientrequest.domain;

import java.time.Instant;

/** Null fields are left unchanged. */
public record UpdateCaseCommand(RequestCategory category, String clientName, String clientRef, String details, Instant dueAt) {

    public UpdateCaseCommand(RequestCategory category, String clientName, String clientRef, String details) {
        this(category, clientName, clientRef, details, null);
    }
}
