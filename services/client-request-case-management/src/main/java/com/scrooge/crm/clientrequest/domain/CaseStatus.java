package com.scrooge.crm.clientrequest.domain;

public enum CaseStatus {
    NEW,
    IN_REVIEW,
    NEEDS_INFORMATION,
    ESCALATED,
    APPROVED,
    REJECTED,
    COMPLETED;

    public boolean isTerminal() {
        return this == REJECTED || this == COMPLETED;
    }
}
