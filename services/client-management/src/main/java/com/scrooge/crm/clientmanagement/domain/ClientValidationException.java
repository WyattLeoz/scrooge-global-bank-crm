package com.scrooge.crm.clientmanagement.domain;

public class ClientValidationException extends RuntimeException {

    private final String field;

    public ClientValidationException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String field() {
        return field;
    }
}

