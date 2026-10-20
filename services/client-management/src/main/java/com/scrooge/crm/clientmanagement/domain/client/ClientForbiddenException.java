package com.scrooge.crm.clientmanagement.domain.client;

public class ClientForbiddenException extends RuntimeException {

    public ClientForbiddenException() {
        super("The operation is not permitted");
    }
}

