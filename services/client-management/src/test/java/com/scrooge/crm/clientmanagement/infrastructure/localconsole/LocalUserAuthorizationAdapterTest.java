package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.security.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDenialReason;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDependencyException;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationFailureReason;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class LocalUserAuthorizationAdapterTest {

    private static final Instant NOW = Instant.parse("2026-10-13T00:00:00Z");

    private final LocalIdentityCatalog catalog = new LocalIdentityCatalog(Scopes.cognito());
    private final LocalUserAuthorizationAdapter adapter =
        new LocalUserAuthorizationAdapter(catalog, Clock.fixed(NOW, ZoneOffset.UTC));

    private AuthorizationCheck check(String presetId) {
        LocalIdentityPreset preset = catalog.require(presetId);
        String subject = preset.userId() == null ? preset.id() : preset.userId().toString();
        return new AuthorizationCheck(subject, "local-console", Instant.EPOCH, true, true);
    }

    @Test
    void grantedAgentResolvesToAnActiveAgentDecision() {
        AuthorizationDecision decision = adapter.check(check("agent.active-assigned"));
        assertThat(decision.granted()).isTrue();
        assertThat(decision.role()).isEqualTo(UserRole.AGENT);
        assertThat(decision.accountStatus()).isEqualTo(UserAccountStatus.ACTIVE);
        assertThat(decision.denialReason()).isNull();
        assertThat(decision.userId()).isNotNull();
        assertThat(decision.checkedAt()).isEqualTo(NOW);
    }

    @Test
    void nonAgentRoleIsGrantedSoTheCallerDeniesRoleNotAgent() {
        AuthorizationDecision decision = adapter.check(check("admin"));
        assertThat(decision.granted()).isTrue();
        assertThat(decision.role()).isEqualTo(UserRole.ADMIN);
    }

    @Test
    void suspendedAgentIsDeniedWithoutReauthentication() {
        AuthorizationDecision decision = adapter.check(check("agent.suspended"));
        assertThat(decision.granted()).isFalse();
        assertThat(decision.denialReason()).isEqualTo(AuthorizationDenialReason.ACCOUNT_NOT_ACTIVE);
        assertThat(decision.denialReason().requiresReauthentication()).isFalse();
    }

    @Test
    void rejectedSessionRequiresReauthentication() {
        AuthorizationDecision decision = adapter.check(check("session.rejected"));
        assertThat(decision.granted()).isFalse();
        assertThat(decision.denialReason()).isEqualTo(AuthorizationDenialReason.SESSION_EXPIRED_ABSOLUTE);
        assertThat(decision.denialReason().requiresReauthentication()).isTrue();
    }

    @Test
    void dependencyFailurePresetThrowsSoTheCallerFailsClosedWithServiceUnavailable() {
        assertThatThrownBy(() -> adapter.check(check("auth.dependency-failure")))
            .isInstanceOf(AuthorizationDependencyException.class)
            .extracting(exception -> ((AuthorizationDependencyException) exception).reason())
            .isEqualTo(AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE);
    }

    @Test
    void unknownSubjectFailsValidation() {
        var unknown = new AuthorizationCheck("no-such-subject", "local-console", Instant.EPOCH, true, true);
        assertThatThrownBy(() -> adapter.check(unknown))
            .isInstanceOf(UnknownLocalIdentityException.class);
    }
}
