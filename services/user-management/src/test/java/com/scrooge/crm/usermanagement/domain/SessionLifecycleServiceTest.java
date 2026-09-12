package com.scrooge.crm.usermanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SessionLifecycleServiceTest {

    private static final Instant AUTHENTICATED_AT = Instant.parse("2026-09-12T01:00:00Z");
    private static final Instant NOW = AUTHENTICATED_AT.plusSeconds(10);

    private final CrmSessionRepository sessions = mock(CrmSessionRepository.class);
    private final SessionLifecycleService service = new SessionLifecycleService(
            sessions, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void matchingRefreshFamilyReturnsItsExistingSession() {
        UUID userId = UUID.randomUUID();
        SessionIdentity identity = new SessionIdentity("subject", "family", AUTHENTICATED_AT);
        CrmSession existing = CrmSession.open(UUID.randomUUID(), userId, identity, NOW);
        when(sessions.findByOriginJti(identity.originJti())).thenReturn(Optional.of(existing));

        assertThat(service.open(UUID.randomUUID(), userId, identity)).isSameAs(existing);
    }

    @Test
    void refreshFamilyCannotBeReusedWithAnotherSubject() {
        UUID userId = UUID.randomUUID();
        SessionIdentity existingIdentity = new SessionIdentity(
                "original-subject", "family", AUTHENTICATED_AT);
        CrmSession existing = CrmSession.open(UUID.randomUUID(), userId, existingIdentity, NOW);
        when(sessions.findByOriginJti(existingIdentity.originJti())).thenReturn(Optional.of(existing));
        SessionIdentity mismatched = new SessionIdentity(
                "other-subject", "family", AUTHENTICATED_AT);

        assertThatThrownBy(() -> service.open(UUID.randomUUID(), userId, mismatched))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("existing session identity does not match");
    }
}
