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

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The final authorisation recheck every user-initiated User Management mutation takes immediately
 * before it changes anything.
 *
 * <p>The entry check at the start of the request is not enough on its own: a root may disable or
 * demote the actor, or the actor's session may end, while the request is in flight. So inside the
 * mutation's own transaction this service:
 * <ol>
 *   <li>locks every affected user row - the actor and the target, once each - in ascending stable-ID
 *       order;</li>
 *   <li>then locks the actor's session row;</li>
 *   <li>re-evaluates the actor's current account status, credential transition, session validity
 *       and role under those locks;</li>
 *   <li>then checks the operation against the target's current role, and the target's state.</li>
 * </ol>
 *
 * <p>Because every competing role, status and session mutation takes the same locks in the same
 * order, a concurrent disable or demotion either commits before this reads - and is seen - or
 * waits until this transaction commits. It cannot slip between the recheck and the write.
 *
 * <p>{@link Propagation#MANDATORY}: the locks are only worth anything if the business change and
 * its audit record commit in the same transaction that holds them. A recheck never counts as user
 * activity.
 */
@Service
public class MutationAuthorizationService {

    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final UserPermissionPolicy permissions;
    private final SessionPolicy sessionPolicy;
    private final Clock clock;

    public MutationAuthorizationService(
            CrmUserRepository users,
            CrmSessionRepository sessions,
            UserPermissionPolicy permissions,
            SessionPolicy sessionPolicy,
            Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.permissions = permissions;
        this.sessionPolicy = sessionPolicy;
        this.clock = clock;
    }

    /**
     * Rechecks an operation on another user and returns both rows, locked.
     *
     * @throws ActorAuthorizationException if the actor no longer holds authorised access
     * @throws UserNotFoundException if no user has {@code targetUserId}
     * @throws OperationNotPermittedException if the actor's current role does not permit it
     * @throws UserDeletedException if the actor may manage the target but it is deleted
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizedTarget authorize(Actor actor, UserOperation operation, UUID targetUserId) {
        AuthorizedTarget authorized = lockAndPermit(actor, operation, targetUserId);
        if (authorized.target().status().isTerminal()) {
            throw new UserDeletedException(targetUserId);
        }
        return authorized;
    }

    /**
     * Rechecks a deletion exactly as {@link #authorize} does, except that an already deleted target is
     * returned rather than refused.
     *
     * <p>Only so a replay of the original successful deletion can be answered with its stored outcome:
     * refusing here would mark the caller's transaction rollback-only before it could look the replay
     * up. The caller must refuse anything else against a deleted target. Permission is still decided
     * first, so an actor who may not manage the target learns nothing about its state.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizedTarget authorizeDeletion(Actor actor, UUID targetUserId) {
        return lockAndPermit(actor, UserOperation.DELETE_USER, targetUserId);
    }

    private AuthorizedTarget lockAndPermit(Actor actor, UserOperation operation, UUID targetUserId) {
        requireTargetKind(operation, UserOperation.TargetKind.USER);
        Objects.requireNonNull(targetUserId, "targetUserId must not be null");

        List<CrmUser> locked = lockUsers(actor.userId(), targetUserId);
        CrmUser actingUser = recheckActor(actor, locked);
        CrmUser target = find(locked, targetUserId).orElseThrow(() -> new UserNotFoundException(targetUserId));

        // Permission before target state, so an actor who may not manage the target cannot use
        // the conflict to learn that it is deleted.
        if (!permissions.permits(actingUser.role(), actingUser.id(), operation, target.role(), target.id())) {
            throw new OperationNotPermittedException(operation);
        }
        return new AuthorizedTarget(actingUser, target);
    }

    /** Rechecks an operation on the actor's own account and returns it, locked. */
    @Transactional(propagation = Propagation.MANDATORY)
    public CrmUser authorizeOwn(Actor actor, UserOperation operation) {
        requireTargetKind(operation, UserOperation.TargetKind.SELF);
        CrmUser actingUser = recheckActor(actor, lockUsers(actor.userId()));
        if (!permissions.permits(actingUser.role(), operation)) {
            throw new OperationNotPermittedException(operation);
        }
        return actingUser;
    }

    /**
     * Rechecks logout from the token identity itself.
     *
     * <p>Unlike another mutation, a logout retry must reach the transaction after its own session
     * has been ended. The session remains identity-bound and its owning user is still rechecked
     * under the ordinary user-then-session lock ordering; only {@code TERMINATED} is accepted as
     * the endpoint's idempotent replay state. It never grants the terminated session access to
     * any other operation.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public CrmSession authorizeOwnLogout(SessionIdentity identity) {
        Objects.requireNonNull(identity, "identity must not be null");
        CrmSession observed = sessions.findByOriginJti(identity.originJti())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.SESSION_UNKNOWN));
        CrmUser actingUser = find(lockUsers(observed.userId()), observed.userId())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));
        CrmSession session = sessions.findByOriginJtiForUpdate(identity.originJti())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.SESSION_UNKNOWN));
        if (!session.userId().equals(actingUser.id())
                || !Objects.equals(session.cognitoSub(), identity.subject())
                || !session.authenticatedAt().equals(identity.authenticatedAt().truncatedTo(ChronoUnit.MICROS))) {
            throw new ActorAuthorizationException(DenialReason.SESSION_IDENTITY_MISMATCH);
        }

        if (session.status() != SessionStatus.TERMINATED) {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            SessionValidity validity = sessionPolicy.evaluate(
                    session.status(), session.authenticatedAt(), session.lastActivityAt(), now);
            if (!validity.permitsAccess()) {
                throw new ActorAuthorizationException(AuthorizationDecision.deniedBySession(validity).denialReason());
            }
        }
        if (!actingUser.status().permitsProtectedAccess()) {
            throw new ActorAuthorizationException(DenialReason.ACCOUNT_NOT_ACTIVE);
        }
        if (actingUser.credentialTransitionId() != null) {
            throw new ActorAuthorizationException(DenialReason.CREDENTIAL_TRANSITION_ACTIVE);
        }
        if (!permissions.permits(actingUser.role(), UserOperation.LOG_OUT)) {
            throw new OperationNotPermittedException(UserOperation.LOG_OUT);
        }
        return session;
    }

    /** Rechecks that the actor may create an account with the requested role, and returns the actor, locked. */
    @Transactional(propagation = Propagation.MANDATORY)
    public CrmUser authorizeCreation(Actor actor, Role requestedRole) {
        CrmUser actingUser = recheckActor(actor, lockUsers(actor.userId()));
        if (!permissions.permitsCreating(actingUser.role(), requestedRole)) {
            throw new OperationNotPermittedException(UserOperation.CREATE_USER);
        }
        return actingUser;
    }

    /**
     * Ordered by the database, not in Java: {@code UUID.compareTo} is signed and disagrees with
     * PostgreSQL's uuid ordering, and the order that matters is the one every transaction locks in.
     */
    private List<CrmUser> lockUsers(UUID... userIds) {
        return users.findAllByIdForUpdate(List.of(userIds).stream().distinct().toList());
    }

    private CrmUser recheckActor(Actor actor, List<CrmUser> lockedUsers) {
        CrmUser actingUser = find(lockedUsers, actor.userId())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));

        CrmSession session = sessions.findByOriginJtiForUpdate(actor.session().originJti())
                .orElseThrow(() -> new ActorAuthorizationException(DenialReason.SESSION_UNKNOWN));
        if (!session.userId().equals(actingUser.id())
                || !Objects.equals(session.cognitoSub(), actor.session().subject())
                || !session.authenticatedAt().equals(actor.session().authenticatedAt().truncatedTo(ChronoUnit.MICROS))) {
            throw new ActorAuthorizationException(DenialReason.SESSION_IDENTITY_MISMATCH);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        SessionValidity validity = sessionPolicy.evaluate(
                session.status(), session.authenticatedAt(), session.lastActivityAt(), now);
        if (!validity.permitsAccess()) {
            throw new ActorAuthorizationException(AuthorizationDecision.deniedBySession(validity).denialReason());
        }
        if (!actingUser.status().permitsProtectedAccess()) {
            throw new ActorAuthorizationException(DenialReason.ACCOUNT_NOT_ACTIVE);
        }
        if (actingUser.credentialTransitionId() != null) {
            throw new ActorAuthorizationException(DenialReason.CREDENTIAL_TRANSITION_ACTIVE);
        }
        return actingUser;
    }

    private static Optional<CrmUser> find(List<CrmUser> users, UUID userId) {
        return users.stream().filter(user -> user.id().equals(userId)).findFirst();
    }

    private static void requireTargetKind(UserOperation operation, UserOperation.TargetKind expected) {
        Objects.requireNonNull(operation, "operation must not be null");
        if (operation.targetKind() != expected) {
            throw new IllegalArgumentException(operation + " is not a " + expected + " operation");
        }
    }
}
