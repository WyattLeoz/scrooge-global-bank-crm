package com.scrooge.crm.usermanagement.domain.authorization;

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
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/**
 * The final recheck's decisions and lock order.
 *
 * <p><b>Repositories are Mockito mocks.</b> This proves which rows are asked for, in which order,
 * and what is decided from them. That the locks actually block a concurrent disable, and that
 * {@code MANDATORY} refuses to run outside a transaction, is proven in
 * {@code MutationAuthorizationIT}.
 */
class MutationAuthorizationServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-14T02:00:00Z");
    private static final Instant AUTH_TIME = NOW.minusSeconds(60);

    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final CrmSessionRepository sessions = mock(CrmSessionRepository.class);
    private final MutationAuthorizationService service = new MutationAuthorizationService(
            users, sessions, new UserPermissionPolicy(), SessionPolicy.defaults(), Clock.fixed(NOW, ZoneOffset.UTC));

    private static CrmUser active(Role role) {
        UUID id = UUID.randomUUID();
        CrmUser user = role == Role.ROOT_ADMIN
                ? CrmUser.bootstrapRoot(id, "Root", "Admin", "root-" + id + "@example.test", NOW.minus(Duration.ofDays(1)))
                : CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", role, NOW.minus(Duration.ofDays(1)));
        user.activate("sub-" + id, NOW.minus(Duration.ofHours(23)));
        return user;
    }

    private static Actor signedIn(CrmUser user, Instant authTime) {
        return new Actor(user.id(), user.role(), new SessionIdentity(user.cognitoSub(), "family-" + user.id(), authTime));
    }

    private static Actor signedIn(CrmUser user) {
        return signedIn(user, AUTH_TIME);
    }

    private CrmSession sessionOf(Actor actor) {
        CrmSession session = CrmSession.open(UUID.randomUUID(), actor.userId(), actor.session(), actor.session().authenticatedAt());
        when(sessions.findByOriginJtiForUpdate(actor.session().originJti())).thenReturn(Optional.of(session));
        return session;
    }

    private void locked(CrmUser... rows) {
        when(users.findAllByIdForUpdate(any())).thenReturn(List.of(rows));
    }

    private static void assertActorDenied(Runnable recheck, DenialReason reason) {
        assertThatThrownBy(recheck::run)
                .isInstanceOfSatisfying(ActorAuthorizationException.class, denied -> assertThat(denied.reason()).isEqualTo(reason));
    }

    @Test
    void anAdministratorMayDisableAnAgentAndReceivesBothRowsLockedUsersFirst() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        sessionOf(actor);
        locked(agent, admin);

        AuthorizedTarget authorized = service.authorize(actor, UserOperation.DISABLE_USER, agent.id());

        assertThat(authorized.actor()).isSameAs(admin);
        assertThat(authorized.target()).isSameAs(agent);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UUID>> lockedIds = ArgumentCaptor.forClass(List.class);
        InOrder order = inOrder(users, sessions);
        order.verify(users).findAllByIdForUpdate(lockedIds.capture());
        order.verify(sessions).findByOriginJtiForUpdate(actor.session().originJti());
        assertThat(lockedIds.getValue()).containsExactlyInAnyOrder(admin.id(), agent.id());
    }

    @Test
    void actingOnOneselfLocksTheUserOnce() {
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(agent);
        sessionOf(actor);
        locked(agent);

        service.authorize(actor, UserOperation.UPDATE_USER_NAME, agent.id());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UUID>> lockedIds = ArgumentCaptor.forClass(List.class);
        verify(users).findAllByIdForUpdate(lockedIds.capture());
        assertThat(lockedIds.getValue()).containsExactly(agent.id());
    }

    @Test
    void theActorsCurrentRoleDecidesNotTheRoleSeenAtEntry() {
        CrmUser nowAnAgent = active(Role.AGENT);
        CrmUser target = active(Role.AGENT);
        Actor enteredAsAdmin = new Actor(nowAnAgent.id(), Role.ADMIN,
                new SessionIdentity(nowAnAgent.cognitoSub(), "family-1", AUTH_TIME));
        sessionOf(enteredAsAdmin);
        locked(nowAnAgent, target);

        assertThatThrownBy(() -> service.authorize(enteredAsAdmin, UserOperation.DISABLE_USER, target.id()))
                .isInstanceOf(OperationNotPermittedException.class);
    }

    @Test
    void anActorDisabledSinceEntryIsRefused() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        sessionOf(actor);
        admin.disable(NOW);
        locked(admin, agent);

        assertActorDenied(() -> service.authorize(actor, UserOperation.DISABLE_USER, agent.id()), DenialReason.ACCOUNT_NOT_ACTIVE);
    }

    @Test
    void anActorWithAPendingCredentialTransitionIsRefused() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        sessionOf(actor);
        admin.beginCredentialTransition(UUID.randomUUID(), CredentialTransitionType.PASSWORD_CHANGE, NOW);
        locked(admin, agent);

        assertActorDenied(() -> service.authorize(actor, UserOperation.DISABLE_USER, agent.id()),
                DenialReason.CREDENTIAL_TRANSITION_ACTIVE);
    }

    @Test
    void anActorWhoseSessionEndedIsRefused() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        sessionOf(actor).terminate(SessionTerminationReason.LOGOUT, NOW);
        locked(admin, agent);

        assertActorDenied(() -> service.authorize(actor, UserOperation.DISABLE_USER, agent.id()), DenialReason.SESSION_TERMINATED);
    }

    @Test
    void anAlreadyTerminatedMatchingSessionIsPermittedOnlyForItsLogoutReplay() {
        CrmUser agent = active(Role.AGENT);
        SessionIdentity identity = signedIn(agent).session();
        CrmSession session = CrmSession.open(UUID.randomUUID(), agent.id(), identity, AUTH_TIME);
        session.terminate(SessionTerminationReason.LOGOUT, NOW);
        when(sessions.findByOriginJti(identity.originJti())).thenReturn(Optional.of(session));
        when(sessions.findByOriginJtiForUpdate(identity.originJti())).thenReturn(Optional.of(session));
        locked(agent);

        assertThat(service.authorizeOwnLogout(identity)).isSameAs(session);

        InOrder order = inOrder(users, sessions);
        order.verify(users).findAllByIdForUpdate(any());
        order.verify(sessions).findByOriginJtiForUpdate(identity.originJti());
    }

    @Test
    void anActorWhoseSessionPassedItsAbsoluteDeadlineIsRefused() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin, NOW.minus(Duration.ofHours(9)));
        sessionOf(actor);
        locked(admin, agent);

        assertActorDenied(() -> service.authorize(actor, UserOperation.DISABLE_USER, agent.id()),
                DenialReason.SESSION_EXPIRED_ABSOLUTE);
    }

    @Test
    void anActorWithNoSessionIsRefused() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        when(sessions.findByOriginJtiForUpdate(actor.session().originJti())).thenReturn(Optional.empty());
        locked(admin, agent);

        assertActorDenied(() -> service.authorize(actor, UserOperation.DISABLE_USER, agent.id()), DenialReason.SESSION_UNKNOWN);
    }

    @Test
    void aSessionEstablishedForAnotherTokenIsRefused() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        CrmSession foreign = CrmSession.open(UUID.randomUUID(), admin.id(),
                new SessionIdentity("another-subject", actor.session().originJti(), AUTH_TIME), AUTH_TIME);
        when(sessions.findByOriginJtiForUpdate(actor.session().originJti())).thenReturn(Optional.of(foreign));
        locked(admin, agent);

        assertActorDenied(() -> service.authorize(actor, UserOperation.DISABLE_USER, agent.id()),
                DenialReason.SESSION_IDENTITY_MISMATCH);
    }

    @Test
    void anUnknownTargetIsNotFound() {
        CrmUser admin = active(Role.ADMIN);
        Actor actor = signedIn(admin);
        sessionOf(actor);
        locked(admin);

        assertThatThrownBy(() -> service.authorize(actor, UserOperation.DISABLE_USER, UUID.randomUUID()))
                .isInstanceOf(UserNotFoundException.class);
    }

    @Test
    void aDeletedTargetTheActorMayManageConflicts() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        agent.softDelete(NOW);
        Actor actor = signedIn(admin);
        sessionOf(actor);
        locked(admin, agent);

        assertThatThrownBy(() -> service.authorize(actor, UserOperation.ENABLE_USER, agent.id()))
                .isInstanceOf(UserDeletedException.class);
    }

    @Test
    void aDeletedTargetTheActorMayNotManageIsForbiddenSoItsStateIsNotRevealed() {
        CrmUser agentActor = active(Role.AGENT);
        CrmUser deletedAgent = active(Role.AGENT);
        deletedAgent.softDelete(NOW);
        Actor actor = signedIn(agentActor);
        sessionOf(actor);
        locked(agentActor, deletedAgent);

        assertThatThrownBy(() -> service.authorize(actor, UserOperation.ENABLE_USER, deletedAgent.id()))
                .isInstanceOf(OperationNotPermittedException.class);
    }

    @Test
    void deletionReturnsAnAlreadyDeletedTargetSoItsReplayCanBeAnswered() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        agent.softDelete(NOW);
        Actor actor = signedIn(admin);
        sessionOf(actor);
        locked(admin, agent);

        AuthorizedTarget authorized = service.authorizeDeletion(actor, agent.id());

        assertThat(authorized.actor()).isSameAs(admin);
        assertThat(authorized.target()).isSameAs(agent);
    }

    @Test
    void deletionStillRefusesATargetTheActorMayNotManageBeforeRevealingItsState() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser root = active(Role.ROOT_ADMIN);
        CrmUser deletedAdmin = active(Role.ADMIN);
        deletedAdmin.softDelete(NOW);
        Actor actor = signedIn(admin);
        sessionOf(actor);
        locked(admin, root, deletedAdmin);

        assertThatThrownBy(() -> service.authorizeDeletion(actor, root.id())).isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.authorizeDeletion(actor, admin.id())).isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.authorizeDeletion(actor, deletedAdmin.id())).isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.authorizeDeletion(actor, UUID.randomUUID())).isInstanceOf(UserNotFoundException.class);
    }

    @Test
    void deletionRechecksTheActorLikeEveryOtherMutation() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        sessionOf(actor).terminate(SessionTerminationReason.LOGOUT, NOW);
        locked(admin, agent);

        assertActorDenied(() -> service.authorizeDeletion(actor, agent.id()), DenialReason.SESSION_TERMINATED);
    }

    @Test
    void anOrdinaryAdministratorCannotDisableAnotherAdministrator() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser otherAdmin = active(Role.ADMIN);
        Actor actor = signedIn(admin);
        sessionOf(actor);
        locked(admin, otherAdmin);

        assertThatThrownBy(() -> service.authorize(actor, UserOperation.DISABLE_USER, otherAdmin.id()))
                .isInstanceOf(OperationNotPermittedException.class);
    }

    @Test
    void theRecheckNeverCountsAsActivity() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        sessionOf(actor);
        locked(admin, agent);

        service.authorize(actor, UserOperation.DISABLE_USER, agent.id());

        verify(sessions, never()).recordQualifyingActivity(any(), any(), any(), any());
    }

    @Test
    void ownOperationsReturnTheLockedActorAndRejectTargetedOperations() {
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(agent);
        sessionOf(actor);
        locked(agent);

        assertThat(service.authorizeOwn(actor, UserOperation.UPDATE_OWN_NAME)).isSameAs(agent);
        assertThatIllegalArgumentException().isThrownBy(() -> service.authorizeOwn(actor, UserOperation.DISABLE_USER));
    }

    @Test
    void creationIsDecidedByTheActorsCurrentRoleAndTheRequestedRole() {
        CrmUser admin = active(Role.ADMIN);
        Actor adminActor = signedIn(admin);
        sessionOf(adminActor);
        locked(admin);

        assertThat(service.authorizeCreation(adminActor, Role.AGENT)).isSameAs(admin);
        assertThatThrownBy(() -> service.authorizeCreation(adminActor, Role.ADMIN))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThatThrownBy(() -> service.authorizeCreation(adminActor, Role.ROOT_ADMIN))
                .isInstanceOf(OperationNotPermittedException.class);
    }
}
