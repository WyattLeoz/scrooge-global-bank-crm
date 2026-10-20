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

import java.util.Objects;
import java.util.UUID;

/**
 * The confirmed User Management permission matrix, and nothing else.
 *
 * <p>Pure: no Spring, no I/O, no clock. Every decision takes the actor's and target's
 * <em>current</em> roles as arguments, so the caller must read them from locked, committed rows -
 * never from a token or a request payload. A controller never decides permissions; it calls this
 * through {@link MutationAuthorizationService} or a read service.
 *
 * <p>The rules, from the confirmed decisions in spec section 3:
 * <ul>
 *   <li>Root is protected: no ordinary operation disables, deletes, resets or recovers it, and
 *       root may change only its own email, through the fresh-authentication workflow.</li>
 *   <li>Ordinary Admins manage Agents only - never themselves, another Admin or root.</li>
 *   <li>Only root manages non-root Admins, creates Admins and promotes Agents.</li>
 *   <li>Everyone may view their own profile and edit their own name; nobody authorises their own
 *       disable, deletion, reset, MFA recovery or invitation.</li>
 * </ul>
 *
 * <p>Invitation resend is not stated separately in the spec; it follows the creation permissions,
 * since resending is part of the same onboarding an authorised administrator started.
 */
public final class UserPermissionPolicy {

    /** For operations decided by the actor's role alone, or acting only on the actor's own account. */
    public boolean permits(Role actorRole, UserOperation operation) {
        Objects.requireNonNull(actorRole, "actorRole must not be null");
        return switch (operation.targetKind()) {
            case NONE -> actorRole.isAdministrator();
            case SELF -> true;
            case ROLE, USER -> throw new IllegalArgumentException(operation + " needs a target");
        };
    }

    /** Whether the actor may create an account with the requested role. Root is never creatable. */
    public boolean permitsCreating(Role actorRole, Role requestedRole) {
        Objects.requireNonNull(actorRole, "actorRole must not be null");
        Objects.requireNonNull(requestedRole, "requestedRole must not be null");
        return administers(actorRole, requestedRole);
    }

    /**
     * For operations on another existing user - or on the actor's own account through the same
     * route, which the {@code actorUserId}/{@code targetUserId} comparison detects.
     */
    public boolean permits(Role actorRole, UUID actorUserId, UserOperation operation, Role targetRole, UUID targetUserId) {
        Objects.requireNonNull(actorRole, "actorRole must not be null");
        Objects.requireNonNull(actorUserId, "actorUserId must not be null");
        Objects.requireNonNull(targetRole, "targetRole must not be null");
        Objects.requireNonNull(targetUserId, "targetUserId must not be null");
        if (operation.targetKind() != UserOperation.TargetKind.USER) {
            throw new IllegalArgumentException(operation + " does not act on another user");
        }
        boolean self = actorUserId.equals(targetUserId);

        return switch (operation) {
            case VIEW_USER -> permitsViewing(actorRole, actorUserId, targetUserId);
            case UPDATE_USER_NAME -> self || administers(actorRole, targetRole);
            case START_PROMOTION, COMPLETE_PROMOTION, CANCEL_PROMOTION, TRANSFER_PROMOTION_CLIENTS -> actorRole == Role.ROOT_ADMIN && targetRole == Role.AGENT;
            case COMPLETE_PROMOTION_REPLAY -> actorRole == Role.ROOT_ADMIN && targetRole == Role.ADMIN;
            // Root's own change additionally requires a fresh authentication, enforced by that workflow.
            case REQUEST_EMAIL_CHANGE -> self ? actorRole == Role.ROOT_ADMIN : administers(actorRole, targetRole);
            case DISABLE_USER, ENABLE_USER, DELETE_USER, INITIATE_PASSWORD_RESET, START_MFA_RECOVERY, RESEND_INVITATION ->
                    !self && administers(actorRole, targetRole);
            default -> throw new IllegalArgumentException(operation + " does not act on another user");
        };
    }

    /**
     * Whether the actor may read this user's profile. Decided by the actor alone - their own
     * profile, or any profile for an administrator - so a read can refuse before looking the
     * target up, and an Agent cannot learn whether another user ID exists.
     */
    public boolean permitsViewing(Role actorRole, UUID actorUserId, UUID targetUserId) {
        Objects.requireNonNull(actorRole, "actorRole must not be null");
        Objects.requireNonNull(actorUserId, "actorUserId must not be null");
        Objects.requireNonNull(targetUserId, "targetUserId must not be null");
        return actorUserId.equals(targetUserId) || actorRole.isAdministrator();
    }

    /** Admins and root manage Agents; only root manages Admins; nobody manages root. */
    private static boolean administers(Role actorRole, Role targetRole) {
        return switch (targetRole) {
            case AGENT -> actorRole.isAdministrator();
            case ADMIN -> actorRole == Role.ROOT_ADMIN;
            case ROOT_ADMIN -> false;
        };
    }
}
