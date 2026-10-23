package com.scrooge.crm.engagementoutreach.domain.access;

/** The three CRM roles fixed by the module brief. User Management is the source of truth. */
public enum Role {
    AGENT, ADMIN, ROOT_ADMIN;

    /** ADMIN and ROOT_ADMIN share every outreach admin permission. */
    public boolean isAdmin() {
        return this == ADMIN || this == ROOT_ADMIN;
    }
}
