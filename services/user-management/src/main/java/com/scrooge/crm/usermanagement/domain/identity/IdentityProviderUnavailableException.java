package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

/**
 * A synchronous identity-provider read could not be answered. Callers fail closed: onboarding
 * stays pending rather than completing on an unverified provider state.
 */
public class IdentityProviderUnavailableException extends RuntimeException {

    public IdentityProviderUnavailableException(String code) {
        super("identity provider unavailable: " + code);
    }
}
