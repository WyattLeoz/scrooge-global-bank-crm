package com.scrooge.crm.usermanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthorizationCheckServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-12T01:00:00Z");
    private static final SessionIdentity IDENTITY = new SessionIdentity(
            "subject", "origin-jti", NOW.minusSeconds(60));

    private final CrmSessionRepository sessions = mock(CrmSessionRepository.class);
    private final AuthorizationCheckService service = new AuthorizationCheckService(
            sessions, SessionPolicy.defaults(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void activeAccountWithoutCredentialTransitionIsGranted() {
        AuthorizationSnapshot snapshot = snapshot(null);
        when(sessions.findAuthorizationSnapshot(
                        IDENTITY.subject(), IDENTITY.originJti(), IDENTITY.authenticatedAt()))
                .thenReturn(Optional.of(snapshot));

        AuthorizationDecision decision = service.check(IDENTITY, new SessionActivity(false, true));

        assertThat(decision.granted()).isTrue();
        assertThat(decision.userId()).isEqualTo(snapshot.userId());
    }

    @Test
    void credentialTransitionDeniesAccessWithoutRecordingActivity() {
        when(sessions.findAuthorizationSnapshot(
                        IDENTITY.subject(), IDENTITY.originJti(), IDENTITY.authenticatedAt()))
                .thenReturn(Optional.of(snapshot(UUID.randomUUID())));

        AuthorizationDecision decision = service.check(IDENTITY, new SessionActivity(true, true));

        assertThat(decision.granted()).isFalse();
        assertThat(decision.denialReason())
                .isEqualTo(AuthorizationDecision.DenialReason.CREDENTIAL_TRANSITION_ACTIVE);
        verify(sessions, never()).findByOriginJti(IDENTITY.originJti());
    }

    private static AuthorizationSnapshot snapshot(UUID credentialTransitionId) {
        return new AuthorizationSnapshot(
                UUID.randomUUID(),
                UUID.randomUUID(),
                Role.AGENT,
                AccountStatus.ACTIVE,
                credentialTransitionId,
                SessionStatus.ACTIVE,
                IDENTITY.authenticatedAt(),
                NOW.minusSeconds(10));
    }
}
