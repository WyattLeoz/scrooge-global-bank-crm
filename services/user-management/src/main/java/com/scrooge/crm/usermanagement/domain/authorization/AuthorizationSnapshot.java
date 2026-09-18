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

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The authoritative state one authorisation check needs, read in a single query.
 *
 * <p>A snapshot of committed state at read time — not a decision, and not
 * cacheable. Callers must re-read on every protected request; reusing a previous
 * positive result across requests is exactly what the freshness policy forbids.
 *
 * @param sessionSubject the Cognito subject the session was established for
 * @param authenticatedAt the original {@code auth_time} the session was established with
 */
public record AuthorizationSnapshot(
        UUID sessionId,
        String sessionSubject,
        Instant authenticatedAt,
        Instant lastActivityAt,
        SessionStatus sessionStatus,
        UUID userId,
        Role role,
        AccountStatus accountStatus,
        UUID credentialTransitionId) {

    /**
     * Whether this session was established for the token presenting it. Both the subject and
     * the original authentication time must match; the {@code origin_jti} already did, or this
     * snapshot would not have been found.
     */
    public boolean belongsTo(SessionIdentity identity) {
        return Objects.equals(sessionSubject, identity.subject())
                && Objects.equals(authenticatedAt, identity.authenticatedAt());
    }
}
