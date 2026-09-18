package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.session.*;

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
