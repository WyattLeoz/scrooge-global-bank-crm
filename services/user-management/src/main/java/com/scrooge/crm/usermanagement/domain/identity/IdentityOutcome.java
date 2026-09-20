package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

/**
 * What the identity provider did with one command.
 *
 * <p>Four outcomes, because the failures need different handling: a transient one retries for as
 * long as it takes, while a missing profile or a rejected change will not improve by retrying and
 * needs an operator.
 */
public enum IdentityOutcome {

    /** The provider applied the change, or already held it after an uncertain earlier attempt. */
    SUCCEEDED,

    /** Throttled, unreachable, a server error or a configuration problem. Retryable. */
    TRANSIENT,

    /**
     * The provider holds no profile for this user. Terminal: the spec forbids recreating a missing
     * profile, so it is recorded and alerted instead.
     */
    PROFILE_MISSING,

    /** The provider refused the change on its merits, such as an email alias held by another profile. Terminal. */
    REJECTED
}
