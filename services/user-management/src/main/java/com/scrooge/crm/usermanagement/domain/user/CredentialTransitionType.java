package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

public enum CredentialTransitionType {
    PASSWORD_CHANGE,
    PASSWORD_RESET,
    MFA_RECOVERY,
    EMAIL_CHANGE
}
