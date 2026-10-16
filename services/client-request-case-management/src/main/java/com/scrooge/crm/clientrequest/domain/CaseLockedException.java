package com.scrooge.crm.clientrequest.domain;

public class CaseLockedException extends RuntimeException {

    public CaseLockedException(String caseNumber, CaseStatus status) {
        super("Case " + caseNumber + " is " + status + " and can no longer be edited");
    }
}