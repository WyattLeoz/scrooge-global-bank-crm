package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

/** Safe classification of a synchronous provider credential operation. */
public enum CredentialOperationOutcome {
    SUCCEEDED,
    PASSWORD_POLICY_REJECTED,
    RESET_CODE_INVALID,
    TRANSIENT_FAILURE,
    REJECTED
}
