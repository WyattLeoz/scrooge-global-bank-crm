package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeFinalisationService;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What each provider outcome does to the command row and, for provisioning, to the user.
 *
 * <p><b>Repositories are Mockito mocks.</b> The locking queries, per-user ordering and the
 * transactions these methods run in are proven in {@code IdentityCommandDispatchIT}.
 */
class IdentityCommandClaimServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T02:00:00Z");
    private static final String TOKEN = "batch-token";
    private static final IdentityCommandPolicy POLICY = new IdentityCommandPolicy(
            10, Duration.ofSeconds(30), Duration.ofMinutes(15), 5, Duration.ofMinutes(2));

    private final IdentityCommandOutboxRepository outbox = mock(IdentityCommandOutboxRepository.class);
    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final SessionLifecycleService sessions = mock(SessionLifecycleService.class);
    private final IdentityCommandClaimService claims =
            new IdentityCommandClaimService(outbox, users, POLICY, mock(EmailChangeFinalisationService.class), sessions, Clock.fixed(NOW, ZoneOffset.UTC));

    private static CrmUser pendingUser() {
        UUID id = UUID.randomUUID();
        return CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", Role.AGENT, NOW.minusSeconds(60));
    }

    private static IdentityCommandOutbox pendingCommand(UUID userId, IdentityCommandType type, Instant createdAt) {
        return IdentityCommandOutbox.pending(userId, type, IdentityCommandKey.forRequest(type, userId, "request"), 1, createdAt);
    }

    /** A command claimed under {@link #TOKEN} and findable, locked, by its ID. */
    private IdentityCommandOutbox claimed(CrmUser user, IdentityCommandType type) {
        IdentityCommandOutbox command = pendingCommand(user.id(), type, NOW.minusSeconds(10));
        command.claim(TOKEN, NOW.minusSeconds(5));
        when(outbox.findByIdForUpdate(command.id())).thenReturn(Optional.of(command));
        return command;
    }

    private void locked(CrmUser user) {
        when(users.findAllByIdForUpdate(List.of(user.id()))).thenReturn(List.of(user));
    }

    @Test
    void staleClaimsAreRetriedLaterBecauseTheirAttemptIsAlreadySpent() {
        IdentityCommandOutbox stale = pendingCommand(UUID.randomUUID(), IdentityCommandType.DISABLE_USER, NOW.minusSeconds(600));
        stale.claim("dead-dispatcher", NOW.minusSeconds(300));
        when(outbox.lockStaleClaims(NOW.minus(Duration.ofMinutes(2)), 10)).thenReturn(List.of(stale));

        assertThat(claims.recoverStaleClaims()).containsExactly(Map.entry(stale.id(), IdentityCommandSettlement.RETRY_SCHEDULED));
        assertThat(stale.status()).isEqualTo(IdentityCommandStatus.PENDING);
        assertThat(stale.attemptCount()).isEqualTo(1);
        assertThat(stale.lastError()).isEqualTo(IdentityCommandClaimService.STALE_CLAIM);
    }

    @Test
    void aClaimedBatchIsOwnedByTheBatchToken() {
        IdentityCommandOutbox first = pendingCommand(UUID.randomUUID(), IdentityCommandType.CREATE_USER, NOW);
        when(outbox.lockDispatchableBatch(NOW, 10)).thenReturn(List.of(first));

        assertThat(claims.claimBatch(TOKEN)).containsExactly(first);
        assertThat(first.status()).isEqualTo(IdentityCommandStatus.CLAIMED);
        assertThat(first.claimedBy()).isEqualTo(TOKEN);
    }

    @Test
    void aSuccessfulCommandCompletes() {
        IdentityCommandOutbox command = claimed(pendingUser(), IdentityCommandType.DISABLE_USER);

        assertThat(claims.settle(command.id(), TOKEN, IdentityCommandResult.succeeded()))
                .isEqualTo(IdentityCommandSettlement.COMPLETED);
        assertThat(command.status()).isEqualTo(IdentityCommandStatus.COMPLETED);
    }

    @Test
    void successfulResetTerminatesSessionsOnlyOnce() {
        CrmUser user = pendingUser();
        locked(user);
        IdentityCommandOutbox command = claimed(user, IdentityCommandType.RESET_PASSWORD);
        assertThat(claims.settle(command.id(), TOKEN, IdentityCommandResult.succeeded()))
                .isEqualTo(IdentityCommandSettlement.COMPLETED);
        assertThat(claims.settle(command.id(), TOKEN, IdentityCommandResult.succeeded()))
                .isEqualTo(IdentityCommandSettlement.SKIPPED);
        verify(sessions).terminateAllForUser(user, SessionTerminationReason.PASSWORD_RESET_REQUESTED);
    }

    @Test
    void failedResetDoesNotTerminateSessions() {
        CrmUser user = pendingUser();
        IdentityCommandOutbox command = claimed(user, IdentityCommandType.RESET_PASSWORD);
        claims.settle(command.id(), TOKEN, IdentityCommandResult.rejected("UNSUPPORTED_USER_STATE"));
        org.mockito.Mockito.verifyNoInteractions(sessions);
    }

    @Test
    void aTransientFailureIsRetriedWithItsCodeAndBackoff() {
        IdentityCommandOutbox command = claimed(pendingUser(), IdentityCommandType.DISABLE_USER);

        assertThat(claims.settle(command.id(), TOKEN, IdentityCommandResult.transientFailure("PROVIDER_THROTTLED")))
                .isEqualTo(IdentityCommandSettlement.RETRY_SCHEDULED);
        assertThat(command.status()).isEqualTo(IdentityCommandStatus.PENDING);
        assertThat(command.lastError()).isEqualTo("PROVIDER_THROTTLED");
        assertThat(command.nextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
    }

    @Test
    void aMissingProfileOrARejectedChangeFailsTerminally() {
        IdentityCommandOutbox missing = claimed(pendingUser(), IdentityCommandType.DISABLE_USER);
        IdentityCommandOutbox rejected = claimed(pendingUser(), IdentityCommandType.RESEND_INVITATION);

        assertThat(claims.settle(missing.id(), TOKEN, IdentityCommandResult.profileMissing()))
                .isEqualTo(IdentityCommandSettlement.FAILED);
        assertThat(claims.settle(rejected.id(), TOKEN, IdentityCommandResult.rejected("UNSUPPORTED_USER_STATE")))
                .isEqualTo(IdentityCommandSettlement.FAILED);

        assertThat(missing.status()).isEqualTo(IdentityCommandStatus.FAILED);
        assertThat(missing.lastError()).isEqualTo("PROFILE_MISSING");
        assertThat(rejected.lastError()).isEqualTo("UNSUPPORTED_USER_STATE");
    }

    @Test
    void aSettlementForAClaimThisBatchNoLongerOwnsIsSkippedAndChangesNothing() {
        IdentityCommandOutbox command = claimed(pendingUser(), IdentityCommandType.DISABLE_USER);
        UUID unknown = UUID.randomUUID();
        when(outbox.findByIdForUpdate(unknown)).thenReturn(Optional.empty());

        assertThat(claims.settle(command.id(), "another-batch", IdentityCommandResult.succeeded()))
                .isEqualTo(IdentityCommandSettlement.SKIPPED);
        assertThat(claims.settle(unknown, TOKEN, IdentityCommandResult.succeeded()))
                .isEqualTo(IdentityCommandSettlement.SKIPPED);
        assertThat(command.status()).isEqualTo(IdentityCommandStatus.CLAIMED);
    }

    @Test
    void successfulProvisioningBindsTheSubjectInTheSettlingTransaction() {
        CrmUser user = pendingUser();
        IdentityCommandOutbox command = claimed(user, IdentityCommandType.CREATE_USER);
        locked(user);

        assertThat(claims.settle(command.id(), TOKEN, IdentityCommandResult.succeeded("subject-1")))
                .isEqualTo(IdentityCommandSettlement.COMPLETED);
        assertThat(user.cognitoSub()).isEqualTo("subject-1");
        assertThat(command.status()).isEqualTo(IdentityCommandStatus.COMPLETED);
    }

    @Test
    void provisioningThatReturnsADifferentSubjectFailsAndLeavesTheUserBound() {
        CrmUser user = pendingUser();
        user.bindIdentitySubject("subject-1", NOW.minusSeconds(30));
        IdentityCommandOutbox command = claimed(user, IdentityCommandType.CREATE_USER);
        locked(user);

        assertThat(claims.settle(command.id(), TOKEN, IdentityCommandResult.succeeded("subject-2")))
                .isEqualTo(IdentityCommandSettlement.FAILED);
        assertThat(command.lastError()).isEqualTo(IdentityCommandClaimService.SUBJECT_MISMATCH);
        assertThat(user.cognitoSub()).isEqualTo("subject-1");
    }

    @Test
    void provisioningThatFinishesAfterTheUserWasDeletedCompletesWithoutBinding() {
        CrmUser user = pendingUser();
        user.softDelete(NOW.minusSeconds(30));
        IdentityCommandOutbox command = claimed(user, IdentityCommandType.CREATE_USER);
        locked(user);

        assertThat(claims.settle(command.id(), TOKEN, IdentityCommandResult.succeeded("subject-1")))
                .isEqualTo(IdentityCommandSettlement.SUPERSEDED);
        assertThat(command.status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(command.lastError()).isEqualTo(IdentityCommandClaimService.USER_DELETED_BEFORE_BINDING);
        assertThat(user.cognitoSub()).isNull();
    }

    @Test
    void onlyProvisioningTouchesTheUser() {
        IdentityCommandOutbox command = claimed(pendingUser(), IdentityCommandType.RESEND_INVITATION);

        claims.settle(command.id(), TOKEN, IdentityCommandResult.succeeded());

        verify(users, never()).findAllByIdForUpdate(anyList());
    }

    @Test
    void aSupersededCommandCompletesWithoutAProviderCall() {
        IdentityCommandOutbox command = claimed(pendingUser(), IdentityCommandType.ENABLE_USER);

        assertThat(claims.supersede(command.id(), TOKEN, IdentityCommandClaimService.SUPERSEDED_BY_CRM_STATE))
                .isEqualTo(IdentityCommandSettlement.SUPERSEDED);
        assertThat(command.status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(command.lastError()).isEqualTo(IdentityCommandClaimService.SUPERSEDED_BY_CRM_STATE);
    }

    @Test
    void aDispatchErrorIsRetriedLater() {
        IdentityCommandOutbox command = claimed(pendingUser(), IdentityCommandType.DISABLE_USER);

        assertThat(claims.settleAfterError(command.id(), TOKEN)).isEqualTo(IdentityCommandSettlement.RETRY_SCHEDULED);
        assertThat(command.lastError()).isEqualTo(IdentityCommandClaimService.DISPATCH_ERROR);
        // Already retried and released, so no batch owns it any more.
        assertThat(claims.settleAfterError(command.id(), TOKEN)).isEqualTo(IdentityCommandSettlement.SKIPPED);
    }
}
