package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.*;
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

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import java.util.Objects;

/**
 * The actor passed the entry check but no longer holds authorised access at the final pre-commit
 * recheck: their session ended or expired, or their account was disabled or entered a credential
 * transition while the request was in flight. The pending change is not applied.
 */
public class ActorAuthorizationException extends RuntimeException {

    private final DenialReason reason;

    public ActorAuthorizationException(DenialReason reason) {
        super("actor is no longer authorised: " + reason);
        this.reason = Objects.requireNonNull(reason, "reason must not be null");
    }

    public DenialReason reason() {
        return reason;
    }
}
