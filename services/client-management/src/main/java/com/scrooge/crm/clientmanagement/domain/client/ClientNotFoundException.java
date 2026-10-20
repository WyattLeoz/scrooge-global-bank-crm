package com.scrooge.crm.clientmanagement.domain.client;

public class ClientNotFoundException extends RuntimeException {

    public ClientNotFoundException() {
        super("Client was not found");
    }

    public ClientNotFoundException(String message) {
        super(message);
    }
}

