package com.scrooge.crm.engagementoutreach.domain.attempt;

/** How the client was contacted. */
public enum Channel {
    PHONE("Phone"), SMS("SMS"), EMAIL("Email"), BRANCH("Branch");

    private final String label;

    Channel(String label) {
        this.label = label;
    }

    /** For messages shown to agents, e.g. "Phone is suppressed for this client". */
    public String label() {
        return label;
    }
}
