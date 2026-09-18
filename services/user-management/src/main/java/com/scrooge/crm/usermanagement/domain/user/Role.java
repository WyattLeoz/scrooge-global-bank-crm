package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

/**
 * The three predefined CRM roles.
 *
 * <p>A user holds exactly one role; no account combines Admin and Agent.
 *
 * <p>{@link #ROOT_ADMIN} is a role like the others, but it is never assignable:
 * no API may create, promote to, or demote from it. Only the one-time bootstrap
 * process produces a Root Admin, and the database enforces that at most one
 * exists.
 */
public enum Role {
    ROOT_ADMIN,
    ADMIN,
    AGENT;

    /** Roles an ordinary administrator or root may assign through the API. */
    public boolean isAssignable() {
        return this != ROOT_ADMIN;
    }

    /** True for both administrator roles, where a permission applies to either. */
    public boolean isAdministrator() {
        return this == ROOT_ADMIN || this == ADMIN;
    }
}
