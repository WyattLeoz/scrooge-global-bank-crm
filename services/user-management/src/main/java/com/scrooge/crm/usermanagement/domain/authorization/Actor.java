package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.session.*;

import java.util.Objects;
import java.util.UUID;

/**
 * An authenticated CRM user who passed the current-state entry check for this request.
 *
 * <p>The role is what the entry check read. It is enough to route a read, but a mutation must
 * not trust it: {@link MutationAuthorizationService} re-reads the actor under lock before commit,
 * because the role may have changed since the request began.
 *
 * @param session the token-derived session the request belongs to
 */
public record Actor(UUID userId, Role role, SessionIdentity session) {

    public Actor {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(role, "role must not be null");
        Objects.requireNonNull(session, "session must not be null");
    }
}
