package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.session.*;

import com.scrooge.crm.usermanagement.domain.identity.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MfaRecoveryCompletionServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-16T06:00:00Z");
    private final IdentityProviderPort provider = mock(IdentityProviderPort.class);
    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final SessionLifecycleService sessions = mock(SessionLifecycleService.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final MfaRecoveryCompletionService service = new MfaRecoveryCompletionService(provider, users, sessions, audit,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private static CrmUser recoveringUser() {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", id + "@example.test", Role.AGENT, NOW.minusSeconds(3600));
        user.activate("sub-" + id, NOW.minusSeconds(1800));
        user.beginCredentialTransition(UUID.randomUUID(), CredentialTransitionType.MFA_RECOVERY, NOW.minusSeconds(60));
        return user;
    }

    @Test
    void verifiedReplacementTotpClearsTheMarkerTerminatesSessionsAndAuditsCompletion() {
        CrmUser user = recoveringUser();
        SessionIdentity identity = new SessionIdentity(user.cognitoSub(), "new-family", NOW.minusSeconds(30));
        UUID transitionId = user.credentialTransitionId();
        when(users.findByCognitoSubForUpdate(identity.subject())).thenReturn(Optional.of(user));
        when(provider.findUser(user.id())).thenReturn(Optional.of(new IdentityProfile(identity.subject(), true, false, true)));

        service.complete(identity, new CorrelationId("completion-correlation"));

        assertThat(user.credentialTransitionId()).isNull();
        verify(sessions).terminateAllForUser(user.id(), SessionTerminationReason.MFA_RECOVERED);
        verify(audit).append(AuditIdempotencyKey.forRequest(AuditAction.MFA_RECOVERY_COMPLETED, transitionId.toString()),
                AuditAction.MFA_RECOVERY_COMPLETED, AuditOutcome.SUCCEEDED, user.id(), user.id(),
                new CorrelationId("completion-correlation"), AuditPayload.empty());
    }

    @Test
    void staleAuthenticationCannotCompleteRecoveryOrReadTheProvider() {
        CrmUser user = recoveringUser();
        SessionIdentity stale = new SessionIdentity(user.cognitoSub(), "old-family", NOW.minusSeconds(60));
        when(users.findByCognitoSubForUpdate(stale.subject())).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.complete(stale, new CorrelationId("completion-correlation")))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(provider, sessions, audit);
        assertThat(user.credentialTransitionId()).isNotNull();
    }
}
