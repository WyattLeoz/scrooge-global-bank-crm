package com.scrooge.crm.clientrequest.domain;

/** A reply was asked for on a case that has no client email thread to reply in. */
public class CaseNotRepliableException extends RuntimeException {

    public CaseNotRepliableException(String caseNumber) {
        super("Case " + caseNumber + " was not opened from an email, so there is no thread to reply in");
    }
}
