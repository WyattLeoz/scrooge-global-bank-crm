package com.scrooge.crm.usermanagement.domain.session;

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

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class SessionIdentityTest {

    private static final Instant AUTHENTICATED_AT = Instant.parse("2026-09-12T01:00:00Z");

    @Test
    void blankTokenIdentifiersAreRejected() {
        assertThatThrownBy(() -> new SessionIdentity(" ", "family", AUTHENTICATED_AT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SessionIdentity("subject", " ", AUTHENTICATED_AT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void missingAuthenticationTimeIsRejected() {
        assertThatThrownBy(() -> new SessionIdentity("subject", "family", null))
                .isInstanceOf(NullPointerException.class);
    }
}
