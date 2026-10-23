package com.scrooge.crm.engagementoutreach.domain.admin;

/** No such closure for that client: 404. */
public class ClosureNotFoundException extends RuntimeException {

    public ClosureNotFoundException() {
        super("No such closure for this client");
    }
}
