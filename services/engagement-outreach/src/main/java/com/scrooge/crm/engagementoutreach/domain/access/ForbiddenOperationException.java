package com.scrooge.crm.engagementoutreach.domain.access;

/** The caller is authenticated but may not do this (403). The message is never shown to the caller. */
public class ForbiddenOperationException extends RuntimeException {

    public ForbiddenOperationException(String message) {
        super(message);
    }
}
