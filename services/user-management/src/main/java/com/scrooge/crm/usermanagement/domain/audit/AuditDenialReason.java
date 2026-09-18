package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;
import com.scrooge.crm.usermanagement.domain.session.*;

/**
 * Why an audited operation was refused.
 *
 * <p>A closed vocabulary so no free text ever reaches an audit payload. Free text
 * is how an exception message, a provider response body or a caller-supplied value
 * would eventually leak into the permanent record.
 *
 * <p>Intentionally coarser than {@link AuthorizationDecision.DenialReason}: that enum
 * serves the internal authorization check, where a consuming service needs to know
 * which condition failed, while this one records an administrative refusal without
 * disclosing whether a target exists or what role it holds.
 */
public enum AuditDenialReason {

    /** The actor's role does not permit the operation on this target. */
    NOT_PERMITTED,

    /** The target is the protected root account. */
    ROOT_PROTECTED,

    /** The target is soft-deleted, which is terminal. */
    TARGET_DELETED,

    /** The actor's own account is not in a state that permits protected access. */
    ACCOUNT_NOT_ACTIVE,

    /** The actor's session was unknown, terminated or expired. */
    SESSION_INVALID,

    /** The actor or target has a credential transition in progress. */
    CREDENTIAL_TRANSITION_ACTIVE,

    /** State changed between entry authorization and the final pre-commit recheck. */
    PRECOMMIT_RECHECK_FAILED,

    /** The operation conflicts with the target's current state. */
    STATE_CONFLICT
}
