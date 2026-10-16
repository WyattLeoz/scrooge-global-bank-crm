package com.scrooge.crm.clientrequest.domain;

public class IllegalCaseTransitionException extends RuntimeException {

    public IllegalCaseTransitionException(CaseStatus from, CaseStatus to) {
        super("A case cannot move from " + from + " to " + to);
    }
}