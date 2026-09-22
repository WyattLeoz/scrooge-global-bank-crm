package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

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
    void revocationRejectsTheAmbiguousSecondAndNeverMovesBackward() {
        CrmUser user = activeAgent();
        user.revokeAuthenticationAt(NOW.plusSeconds(2).plusMillis(400));
        user.revokeAuthenticationAt(NOW.plusSeconds(1));

        assertThat(user.rejectsAuthentication(NOW.plusSeconds(2))).isTrue();
        assertThat(user.rejectsAuthentication(NOW.plusSeconds(3))).isFalse();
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

    @Test
    void anIdentitySubjectIsBoundOnceAndRebindingTheSameSubjectChangesNothing() {
        CrmUser user = CrmUser.invite(UUID.randomUUID(), "Pending", "User", "bind@bank.com", Role.AGENT, NOW);

        user.bindIdentitySubject("subject-1", NOW.plusSeconds(1));
        user.bindIdentitySubject("subject-1", NOW.plusSeconds(2));

        assertThat(user.cognitoSub()).isEqualTo("subject-1");
        assertThat(user.updatedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(user.status()).isEqualTo(AccountStatus.PENDING);
    }

    @Test
    void aDifferentSubjectIsRefusedAndTheBoundOneIsKept() {
        CrmUser user = CrmUser.invite(UUID.randomUUID(), "Pending", "User", "rebind@bank.com", Role.AGENT, NOW);
        user.bindIdentitySubject("subject-1", NOW.plusSeconds(1));

        assertThatThrownBy(() -> user.bindIdentitySubject("subject-2", NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(user.cognitoSub()).isEqualTo("subject-1");
    }

    @Test
    void aDeletedUserOrABlankSubjectCannotBeBound() {
        CrmUser deleted = CrmUser.invite(UUID.randomUUID(), "Gone", "User", "gone-bind@bank.com", Role.AGENT, NOW);
        deleted.softDelete(NOW.plusSeconds(1));
        CrmUser pending = CrmUser.invite(UUID.randomUUID(), "Pending", "User", "blank-bind@bank.com", Role.AGENT, NOW);

        assertThatThrownBy(() -> deleted.bindIdentitySubject("subject-1", NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(deleted.cognitoSub()).isNull();
        assertThatThrownBy(() -> pending.bindIdentitySubject(" ", NOW.plusSeconds(2)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void identityCommandSequencesAreAllocatedInOrderEvenAfterDeletion() {
        CrmUser user = CrmUser.invite(UUID.randomUUID(), "Sequence", "User", "sequence@bank.com", Role.AGENT, NOW);

        assertThat(user.allocateIdentityCommandSequence()).isEqualTo(1);
        assertThat(user.allocateIdentityCommandSequence()).isEqualTo(2);
        user.softDelete(NOW.plusSeconds(1));
        // Deletion enqueues its DISABLE_USER command after the status change, in the same transaction.
        assertThat(user.allocateIdentityCommandSequence()).isEqualTo(3);
        assertThat(user.identityCommandSequence()).isEqualTo(3);
    }

    @Test
    void activationKeepsTheSubjectProvisioningBound() {
        CrmUser user = CrmUser.invite(UUID.randomUUID(), "Pending", "User", "bound@bank.com", Role.AGENT, NOW);
        user.bindIdentitySubject("subject-1", NOW.plusSeconds(1));

        user.activate("subject-1", NOW.plusSeconds(2));

        assertThat(user.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(user.cognitoSub()).isEqualTo("subject-1");
        assertThat(user.onboardingCompletedAt()).isEqualTo(NOW.plusSeconds(2));
    }

    @Test
    void activationWithADifferentSubjectIsRefusedAndChangesNothing() {
        CrmUser user = CrmUser.invite(UUID.randomUUID(), "Pending", "User", "takeover@bank.com", Role.AGENT, NOW);
        user.bindIdentitySubject("subject-1", NOW.plusSeconds(1));

        assertThatThrownBy(() -> user.activate("subject-2", NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(user.status()).isEqualTo(AccountStatus.PENDING);
        assertThat(user.cognitoSub()).isEqualTo("subject-1");
        assertThat(user.onboardingCompletedAt()).isNull();
        assertThat(user.updatedAt()).isEqualTo(NOW.plusSeconds(1));
    }

    @Test
    void activatingAnUnboundUserBindsTheVerifiedSubject() {
        CrmUser user = CrmUser.invite(UUID.randomUUID(), "Pending", "User", "unbound@bank.com", Role.AGENT, NOW);

        user.activate("subject-1", NOW.plusSeconds(1));

        assertThat(user.cognitoSub()).isEqualTo("subject-1");
        assertThat(user.status()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void thePresentationEmailIsStoredTrimmedWithACaseInsensitiveKey() {
        CrmUser user = CrmUser.invite(UUID.randomUUID(), "Ada", "Lovelace", "  Ada@Bank.com ", Role.AGENT, NOW);

        assertThat(user.email()).isEqualTo("Ada@Bank.com");
        assertThat(user.emailNormalized()).isEqualTo("ada@bank.com");
    }

    private static CrmUser activeAgent() {
        CrmUser user = CrmUser.invite(
                UUID.randomUUID(), "Active", "User", "active@bank.com", Role.AGENT, NOW);
        user.activate("subject", NOW.plusSeconds(1));
        return user;
    }
}
