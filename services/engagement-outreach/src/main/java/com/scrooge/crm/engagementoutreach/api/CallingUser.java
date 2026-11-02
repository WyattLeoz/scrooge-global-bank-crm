package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.domain.access.ForbiddenOperationException;
import com.scrooge.crm.engagementoutreach.domain.access.Role;

/**
 * The authorized caller of the current request, resolved once by the security filters from a
 * fresh authorization check. Declare it as a controller method parameter.
 */
public record CallingUser(String userId, Role role) {

    /** Outreach serves Agents and their clients; admins have no client access (module brief). */
    public CallingUser requireAgent() {
        if (role != Role.AGENT) {
            throw new ForbiddenOperationException("Agent role required");
        }
        return this;
    }
}
