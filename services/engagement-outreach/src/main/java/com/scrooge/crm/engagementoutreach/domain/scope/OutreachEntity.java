package com.scrooge.crm.engagementoutreach.domain.scope;

/**
 * The legal entity this deployment serves, from trusted configuration, never from browser input.
 * Every row Outreach writes carries it, and every read is limited to it.
 */
public interface OutreachEntity {
    String entity();
}
