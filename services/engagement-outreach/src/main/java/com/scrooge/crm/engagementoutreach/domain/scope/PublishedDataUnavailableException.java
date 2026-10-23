package com.scrooge.crm.engagementoutreach.domain.scope;

public class PublishedDataUnavailableException extends RuntimeException {
    public PublishedDataUnavailableException() { super("Fresh client facts are temporarily unavailable"); }
}
