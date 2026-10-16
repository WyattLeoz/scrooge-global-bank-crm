package com.scrooge.crm.clientrequest.domain;

public class CaseValidationException extends RuntimeException {

    private final String field;

    public CaseValidationException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String field() {
        return field;
    }
}