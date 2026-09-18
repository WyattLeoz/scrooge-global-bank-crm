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
 * A sanitised audit payload.
 *
 * <p>A final class rather than a record, deliberately. A record's canonical
 * constructor is as public as the record itself, and the entire point of this type
 * is that an arbitrary string cannot become a payload: the only routes in are
 * {@link #of(AuditChangeSet)}, which can only carry {@link AuditField} values, and
 * {@link #stored(String)}, which exists solely to rehydrate a row this service
 * previously wrote.
 *
 * <p>Because {@link AuditField} has no constant for a credential, a payload cannot
 * contain a password, token, TOTP secret, verification code, reset code or session
 * identifier. That is enforced by the type system rather than by a sanitising step
 * somebody has to remember to call.
 */
public final class AuditPayload {

    private static final AuditPayload EMPTY = new AuditPayload("{}");

    private final String json;

    private AuditPayload(String json) {
        this.json = json;
    }

    /** A payload for an event that records an occurrence rather than a field change. */
    public static AuditPayload empty() {
        return EMPTY;
    }

    public static AuditPayload of(AuditChangeSet changes) {
        Objects.requireNonNull(changes, "changes must not be null");
        return changes.isEmpty() ? EMPTY : new AuditPayload(changes.asJson());
    }

    /**
     * Rehydrates a payload already persisted by this service.
     *
     * <p>Validates only that the value is a JSON object literal. It cannot re-derive
     * the allow-list, because the row was written through {@link #of} in the first
     * place - this is a guard against a corrupt or hand-edited row, not a second
     * sanitisation boundary.
     */
    public static AuditPayload stored(String json) {
        Objects.requireNonNull(json, "json must not be null");
        String trimmed = json.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            throw new IllegalArgumentException("a stored audit payload must be a JSON object");
        }
        return new AuditPayload(trimmed);
    }

    public String json() {
        return json;
    }

    public boolean isEmpty() {
        return EMPTY.json.equals(json);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof AuditPayload that && json.equals(that.json);
    }

    @Override
    public int hashCode() {
        return json.hashCode();
    }

    /**
     * Length only, never the content. An audit payload must not be able to reach an
     * operational log line through a careless string concatenation.
     */
    @Override
    public String toString() {
        return "AuditPayload[length=" + json.length() + "]";
    }
}
