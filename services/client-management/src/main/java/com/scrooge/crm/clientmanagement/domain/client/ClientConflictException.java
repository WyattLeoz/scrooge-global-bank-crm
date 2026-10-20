package com.scrooge.crm.clientmanagement.domain.client;

public class ClientConflictException extends RuntimeException {

    private final String field;

    public ClientConflictException(String field, String message) {
        super(message);
        this.field = field;
    }

    public ClientConflictException(String message) {
        this(null, message);
    }

    public String field() {
        return field;
    }
}
