package com.scrooge.crm.clientmanagement.domain.security;

public final class CurrentSessionRejectedException extends RuntimeException {

    public CurrentSessionRejectedException() {
        super("The current session is not authorized");
    }
}
