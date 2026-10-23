package com.scrooge.crm.engagementoutreach.domain.admin;

/** The client already has an open closure: 409. */
public class AlreadyClosedException extends RuntimeException {

    public AlreadyClosedException() {
        super("The client is already closed to outreach");
    }
}
