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
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequestRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider.Operation;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Which provider call each command makes, which it skips because the user's current CRM state no
 * longer calls for it, and how a call that throws is settled.
 *
 * <p><b>The claim service and user repository are Mockito mocks; the provider is
 * {@link InMemoryIdentityProvider}.</b> Settlement itself is {@code IdentityCommandClaimServiceTest}'s.
 */
class IdentityCommandDispatchServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T02:00:00Z");

    private final IdentityCommandClaimService claims = mock(IdentityCommandClaimService.class);
    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final EmailChangeRequestRepository emailChanges = mock(EmailChangeRequestRepository.class);
    private final InMemoryIdentityProvider provider = new InMemoryIdentityProvider();
    private final IdentityCommandDispatchService dispatch = new IdentityCommandDispatchService(claims, users, emailChanges, provider);

    private CrmUser user(AccountStatus status) {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", Role.AGENT, NOW);
        if (status != AccountStatus.PENDING) {
            user.activate("subject-" + id, NOW);
        }
        if (status == AccountStatus.DISABLED) {
            user.disable(NOW);
        }
        if (status == AccountStatus.DELETED) {
            user.softDelete(NOW);
        }
        when(users.findById(id)).thenReturn(Optional.of(user));
        return user;
    }

    private long nextSequence;

    private IdentityCommandOutbox command(CrmUser user, IdentityCommandType type) {
        return IdentityCommandOutbox.pending(user.id(), type, IdentityCommandKey.forRequest(type, user.id(), "request"),
                ++nextSequence, NOW);
    }

    private void batch(IdentityCommandOutbox... commands) {
        when(claims.recoverStaleClaims()).thenReturn(Map.of());
        when(claims.claimBatch(anyString())).thenReturn(List.of(commands));
        when(claims.settle(any(), anyString(), any())).thenReturn(IdentityCommandSettlement.COMPLETED);
        when(claims.supersede(any(), anyString(), anyString())).thenReturn(IdentityCommandSettlement.SUPERSEDED);
        when(claims.settleAfterError(any(), anyString())).thenReturn(IdentityCommandSettlement.RETRY_SCHEDULED);
    }

    @Test
    void provisioningCreatesTheProfileWithTheCurrentEmailAndSettlesWithItsSubject() {
        CrmUser pending = user(AccountStatus.PENDING);
        IdentityCommandOutbox create = command(pending, IdentityCommandType.CREATE_USER);
        batch(create);

        dispatch.dispatchBatch();

        assertThat(provider.callsFor(pending.id())).containsExactly(Operation.CREATE_USER);
        verify(claims).settle(eq(create.id()), anyString(), eq(IdentityCommandResult.succeeded("subject-" + pending.id())));
    }

    @Test
    void aResendIsSentOnlyWhileTheUserIsStillPending() {
        CrmUser pending = user(AccountStatus.PENDING);
        CrmUser onboarded = user(AccountStatus.ACTIVE);
        provider.holdProfile(pending.id(), "subject-pending");
        IdentityCommandOutbox stillPending = command(pending, IdentityCommandType.RESEND_INVITATION);
        IdentityCommandOutbox alreadyOnboarded = command(onboarded, IdentityCommandType.RESEND_INVITATION);
        batch(stillPending, alreadyOnboarded);

        dispatch.dispatchBatch();

        assertThat(provider.callsFor(pending.id())).containsExactly(Operation.RESEND_INVITATION);
        assertThat(provider.callsFor(onboarded.id())).isEmpty();
        verify(claims).supersede(eq(alreadyOnboarded.id()), anyString(), eq(IdentityCommandClaimService.SUPERSEDED_BY_CRM_STATE));
    }

    @Test
    void anEnableIsSentOnlyForAUserWhoIsCurrentlyActive() {
        CrmUser active = user(AccountStatus.ACTIVE);
        CrmUser disabledAgain = user(AccountStatus.DISABLED);
        CrmUser deleted = user(AccountStatus.DELETED);
        provider.holdProfile(active.id(), "subject-active");
        batch(command(active, IdentityCommandType.ENABLE_USER),
                command(disabledAgain, IdentityCommandType.ENABLE_USER),
                command(deleted, IdentityCommandType.ENABLE_USER));

        dispatch.dispatchBatch();

        assertThat(provider.callsFor(active.id())).containsExactly(Operation.ENABLE_USER);
        // A deleted user is never re-enabled at the provider, including on a retry.
        assertThat(provider.callsFor(disabledAgain.id())).isEmpty();
        assertThat(provider.callsFor(deleted.id())).isEmpty();
    }

    @Test
    void aDisableAndASignOutAreAlwaysSent() {
        CrmUser deleted = user(AccountStatus.DELETED);
        provider.holdProfile(deleted.id(), "subject-deleted");
        batch(command(deleted, IdentityCommandType.DISABLE_USER), command(deleted, IdentityCommandType.GLOBAL_SIGN_OUT));

        dispatch.dispatchBatch();

        assertThat(provider.callsFor(deleted.id())).containsExactly(Operation.DISABLE_USER, Operation.SIGN_OUT_EVERYWHERE);
        assertThat(provider.profile(deleted.id()).orElseThrow().enabled()).isFalse();
    }

    @Test
    void aProviderCallThatThrowsOrAnswersNothingIsRetriedLater() {
        CrmUser throwing = user(AccountStatus.ACTIVE);
        CrmUser silent = user(AccountStatus.ACTIVE);
        IdentityCommandOutbox first = command(throwing, IdentityCommandType.DISABLE_USER);
        IdentityCommandOutbox second = command(silent, IdentityCommandType.DISABLE_USER);
        provider.scriptThrow(Operation.DISABLE_USER, throwing.id(), new IllegalStateException("adapter defect"));
        provider.scriptNext(Operation.DISABLE_USER, silent.id(), null);
        batch(first, second);

        dispatch.dispatchBatch();

        verify(claims).settleAfterError(eq(first.id()), anyString());
        verify(claims).settleAfterError(eq(second.id()), anyString());
        verify(claims, never()).settle(any(), anyString(), any());
    }

    @Test
    void aSettlementFailureAbortsTheRestOfTheBatch() {
        CrmUser first = user(AccountStatus.ACTIVE);
        CrmUser second = user(AccountStatus.ACTIVE);
        batch(command(first, IdentityCommandType.GLOBAL_SIGN_OUT), command(second, IdentityCommandType.GLOBAL_SIGN_OUT));
        provider.holdProfile(first.id(), "subject-first");
        when(claims.settle(any(), anyString(), any())).thenThrow(new IllegalStateException("database unavailable"));

        assertThatThrownBy(dispatch::dispatchBatch).isInstanceOf(IllegalStateException.class);

        // Left claimed for stale-claim recovery, rather than sent without a way to record the answer.
        assertThat(provider.callsFor(second.id())).isEmpty();
    }

    @Test
    void theResultCountsRecoveriesClaimsSettlementsAndFailures() {
        CrmUser missing = user(AccountStatus.ACTIVE);
        CrmUser fine = user(AccountStatus.ACTIVE);
        provider.holdProfile(fine.id(), "subject-fine");
        IdentityCommandOutbox failing = command(missing, IdentityCommandType.DISABLE_USER);
        IdentityCommandOutbox succeeding = command(fine, IdentityCommandType.DISABLE_USER);
        batch(failing, succeeding);
        when(claims.recoverStaleClaims()).thenReturn(Map.of(UUID.randomUUID(), IdentityCommandSettlement.RETRY_SCHEDULED));
        when(claims.settle(eq(failing.id()), anyString(), any())).thenReturn(IdentityCommandSettlement.FAILED);

        IdentityDispatchResult result = dispatch.dispatchBatch();

        assertThat(result.recoveredClaims()).isEqualTo(1);
        assertThat(result.claimed()).isEqualTo(2);
        assertThat(result.settled(IdentityCommandSettlement.FAILED)).isEqualTo(1);
        assertThat(result.settled(IdentityCommandSettlement.COMPLETED)).isEqualTo(1);
        assertThat(result.failedCommandIds()).containsExactly(failing.id());
        assertThat(result.claimedFullBatch(2)).isTrue();
        assertThat(result.claimedFullBatch(3)).isFalse();
    }
}
