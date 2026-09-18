package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.notification.*;

/** A redeemed verification outcome whose state change must commit before returning HTTP 409. */
public class EmailChangeVerificationException extends RuntimeException {
    private final String code;

    public EmailChangeVerificationException(String code) {
        super(code);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
