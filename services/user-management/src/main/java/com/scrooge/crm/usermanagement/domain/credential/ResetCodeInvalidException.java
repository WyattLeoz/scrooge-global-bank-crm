package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

/** Public reset failures that must not reveal code, expiry, or account state. */
public final class ResetCodeInvalidException extends RuntimeException {
    public ResetCodeInvalidException() {
        super("RESET_CODE_INVALID");
    }
}
