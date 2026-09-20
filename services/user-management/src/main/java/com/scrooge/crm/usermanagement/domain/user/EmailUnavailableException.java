package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

/**
 * The requested login email is already reserved - by an active, disabled, pending or deleted user,
 * compared case-insensitively. The address is deliberately absent from the message: exception
 * messages reach operational logs, which must never hold a full email.
 */
public class EmailUnavailableException extends RuntimeException {

    public EmailUnavailableException() {
        super("the requested login email is already reserved");
    }
}
