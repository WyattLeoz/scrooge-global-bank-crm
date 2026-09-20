package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

import java.util.Objects;

/**
 * One before/after pair for one allowed field.
 *
 * <p>An absent side is the empty string rather than {@code null}, so a payload never
 * has to distinguish "no previous value" from "previous value was null" - the audit
 * reader only ever needs to know what changed.
 *
 * <p>A change whose before equals its after is rejected at construction. That is the
 * no-op rule applied at the value level, which is stronger than checking it once in
 * a service: a caller cannot assemble a change set that looks non-empty but records
 * nothing.
 *
 * @param field the allowed field; {@link AuditField} is the sanitisation boundary
 * @param before the value before the change, empty when there was none
 * @param after the value after the change, empty when the value was cleared
 */
public record AuditChange(AuditField field, String before, String after) {

    /**
     * Audit values are identifying, not descriptive. 256 characters comfortably
     * holds a name, email, role or timestamp and stops an unbounded blob from
     * reaching the final store.
     */
    public static final int MAX_VALUE_LENGTH = 256;

    public AuditChange {
        Objects.requireNonNull(field, "field must not be null");
        before = normalise(before, "before");
        after = normalise(after, "after");
        if (before.equals(after)) {
            throw new IllegalArgumentException(
                    "a change whose before equals after is a no-op and must not be audited: " + field);
        }
    }

    /** Records a value being set where there was none. */
    public static AuditChange set(AuditField field, String after) {
        return new AuditChange(field, "", after);
    }

    /** Records a value being cleared. */
    public static AuditChange cleared(AuditField field, String before) {
        return new AuditChange(field, before, "");
    }

    private static String normalise(String value, String side) {
        if (value == null) {
            return "";
        }
        if (value.length() > MAX_VALUE_LENGTH) {
            throw new IllegalArgumentException(
                    side + " value exceeds " + MAX_VALUE_LENGTH + " characters");
        }
        return value;
    }
}
