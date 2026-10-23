package com.scrooge.crm.usermanagement.domain.session;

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
