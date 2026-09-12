package com.scrooge.crm.usermanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CrmUserTest {
    private static final Instant NOW = Instant.parse("2026-09-11T10:00:00Z");

    @Test
    void deletedUserCannotBeRenamedEnabledOrPromoted() {
        CrmUser user = CrmUser.invite(UUID.randomUUID(), "A", "User", "a@bank.com", Role.AGENT, NOW);
        UUID transitionId = UUID.randomUUID();
        user.beginCredentialTransition(
                transitionId, CredentialTransitionType.PASSWORD_RESET, NOW.plusMillis(500));
        user.softDelete(NOW.plusSeconds(1));

        assertThatThrownBy(() -> user.renameTo("B", "User", NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> user.enable(NOW.plusSeconds(2))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> user.promoteToAdmin(NOW.plusSeconds(2))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> user.clearCredentialTransition(transitionId, NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rootCannotUseNormalDisableOrDeletePaths() {
        CrmUser root = CrmUser.bootstrapRoot(UUID.randomUUID(), "Root", "Admin", "root@bank.com", NOW);

        assertThatThrownBy(() -> root.disable(NOW.plusSeconds(1))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> root.softDelete(NOW.plusSeconds(1))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void pendingUserCannotBeDisabledAndReenabledAroundOnboarding() {
        CrmUser user = CrmUser.invite(
                UUID.randomUUID(), "Pending", "User", "pending@bank.com", Role.AGENT, NOW);

        assertThatThrownBy(() -> user.disable(NOW.plusSeconds(1)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(user.status()).isEqualTo(AccountStatus.PENDING);
    }

    @Test
    void activeUserCanBeDisabledAndReenabled() {
        CrmUser user = activeAgent();

        user.disable(NOW.plusSeconds(2));
        assertThat(user.status()).isEqualTo(AccountStatus.DISABLED);
        user.enable(NOW.plusSeconds(3));
        assertThat(user.status()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void activeAgentCanBeRenamedAndPromoted() {
        CrmUser user = activeAgent();

        user.renameTo("Renamed", "Agent", NOW.plusSeconds(2));
        user.promoteToAdmin(NOW.plusSeconds(3));

        assertThat(user.firstName()).isEqualTo("Renamed");
        assertThat(user.lastName()).isEqualTo("Agent");
        assertThat(user.role()).isEqualTo(Role.ADMIN);
    }

    @Test
    void credentialTransitionBlocksProtectedAccessUntilMatchingClear() {
        CrmUser user = activeAgent();
        UUID transitionId = UUID.randomUUID();
        user.beginCredentialTransition(transitionId, CredentialTransitionType.PASSWORD_CHANGE, NOW.plusSeconds(2));

        assertThat(user.permitsProtectedAccess()).isFalse();
        assertThatThrownBy(() -> user.clearCredentialTransition(UUID.randomUUID(), NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);
        user.clearCredentialTransition(transitionId, NOW.plusSeconds(3));
        assertThat(user.permitsProtectedAccess()).isTrue();
    }

    @Test
    void invalidCredentialTransitionDoesNotPartiallyMutateUser() {
        CrmUser user = activeAgent();

        assertThatThrownBy(() -> user.beginCredentialTransition(
                        UUID.randomUUID(), null, NOW.plusSeconds(2)))
                .isInstanceOf(NullPointerException.class);
        assertThat(user.credentialTransitionId()).isNull();
        assertThat(user.credentialTransitionType()).isNull();
        assertThat(user.credentialTransitionStartedAt()).isNull();
        assertThatThrownBy(() -> user.clearCredentialTransition(null, NOW.plusSeconds(3)))
                .isInstanceOf(NullPointerException.class);
    }

    private static CrmUser activeAgent() {
        CrmUser user = CrmUser.invite(
                UUID.randomUUID(), "Active", "User", "active@bank.com", Role.AGENT, NOW);
        user.activate("subject", NOW.plusSeconds(1));
        return user;
    }
}
