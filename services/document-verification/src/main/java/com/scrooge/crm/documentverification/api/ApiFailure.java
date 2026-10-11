package com.scrooge.crm.documentverification.api;

public class ApiFailure extends RuntimeException {
    public final int status;
    public ApiFailure(int status, String message) { super(message); this.status = status; }
}
