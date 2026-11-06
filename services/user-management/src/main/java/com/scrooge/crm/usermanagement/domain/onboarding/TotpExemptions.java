package com.scrooge.crm.usermanagement.domain.onboarding;

/**
 * Staff who may be activated without an authenticator app. Everyone else needs an active TOTP factor
 * before a pending account becomes active. The list is deployment configuration, for evaluation
 * accounts only; an empty list exempts nobody.
 */
public interface TotpExemptions {

    TotpExemptions NONE = email -> false;

    /** Whether this address, compared case-insensitively, is exempt. */
    boolean exempt(String email);
}
