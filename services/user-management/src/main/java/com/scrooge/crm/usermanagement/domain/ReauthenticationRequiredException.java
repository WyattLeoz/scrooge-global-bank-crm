package com.scrooge.crm.usermanagement.domain;

/** A high-impact root action requires a session authenticated within five minutes. */
public class ReauthenticationRequiredException extends RuntimeException {
    public ReauthenticationRequiredException() {
        super("recent reauthentication is required");
    }
}
