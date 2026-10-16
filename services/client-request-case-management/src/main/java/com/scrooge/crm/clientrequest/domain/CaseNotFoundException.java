package com.scrooge.crm.clientrequest.domain;

/** Also raised for a case that belongs to another agent, so existence is never leaked. */
public class CaseNotFoundException extends RuntimeException {

    public CaseNotFoundException(String caseNumber) {
        super("Case " + caseNumber + " was not found");
    }
}