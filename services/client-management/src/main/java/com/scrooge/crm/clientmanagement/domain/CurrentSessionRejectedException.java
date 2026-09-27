package com.scrooge.crm.clientmanagement.domain;

public final class CurrentSessionRejectedException extends RuntimeException {

    public CurrentSessionRejectedException() {
        super("The current session is not authorized");
    }
}
