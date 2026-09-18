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

import java.util.UUID;

/**
 * The result of one authorisation check.
 *
 * <p>Carries the reason on denial so the consuming service and the audit trail
 * can record why, rather than logging an unexplained 403.
 *
 * <p>Role and status are populated only when access is granted. A denied check
 * discloses nothing about the account beyond the reason — a caller must not be
 * able to probe for the existence or role of a user through a denied check.
 */
public record AuthorizationDecision(
        boolean granted, UUID userId, Role role, AccountStatus accountStatus, DenialReason denialReason) {

    public enum DenialReason {
        SESSION_UNKNOWN,
        SESSION_TERMINATED,
        SESSION_EXPIRED_INACTIVITY,
        SESSION_EXPIRED_ABSOLUTE,

        /**
         * A session exists for this {@code origin_jti} but was established for another subject
         * or authentication time. It is never reopened or replaced; a refreshed token that
         * changed {@code auth_time} lands here rather than silently creating a new session.
         */
        SESSION_IDENTITY_MISMATCH,

        /** No CRM user is bound to the token's subject, so no session can be established. */
        ACCOUNT_UNKNOWN,

        ACCOUNT_NOT_ACTIVE,
        CREDENTIAL_TRANSITION_ACTIVE;

        /**
         * Whether the refusal concerns the session rather than the account. A session refusal
         * means the user must sign in again (401); an account refusal means they are forbidden
         * (403), and signing in again would not help.
         */
        public boolean concernsSession() {
            return switch (this) {
                case SESSION_UNKNOWN, SESSION_TERMINATED, SESSION_EXPIRED_INACTIVITY, SESSION_EXPIRED_ABSOLUTE,
                        SESSION_IDENTITY_MISMATCH -> true;
                case ACCOUNT_UNKNOWN, ACCOUNT_NOT_ACTIVE, CREDENTIAL_TRANSITION_ACTIVE -> false;
            };
        }
    }

    public static AuthorizationDecision granted(UUID userId, Role role, AccountStatus accountStatus) {
        return new AuthorizationDecision(true, userId, role, accountStatus, null);
    }

    public static AuthorizationDecision denied(DenialReason reason) {
        return new AuthorizationDecision(false, null, null, null, reason);
    }

    /** Maps a session verdict onto the matching denial reason. */
    public static AuthorizationDecision deniedBySession(SessionValidity validity) {
        return denied(switch (validity) {
            case UNKNOWN -> DenialReason.SESSION_UNKNOWN;
            case TERMINATED -> DenialReason.SESSION_TERMINATED;
            case EXPIRED_INACTIVITY -> DenialReason.SESSION_EXPIRED_INACTIVITY;
            case EXPIRED_ABSOLUTE -> DenialReason.SESSION_EXPIRED_ABSOLUTE;
            case VALID -> throw new IllegalArgumentException("VALID is not a denial");
        });
    }
}
