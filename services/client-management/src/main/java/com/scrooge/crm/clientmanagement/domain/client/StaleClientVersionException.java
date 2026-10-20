package com.scrooge.crm.clientmanagement.domain.client;

public class StaleClientVersionException extends RuntimeException {

    public StaleClientVersionException() {
        super("The client was modified by another request");
    }
}

