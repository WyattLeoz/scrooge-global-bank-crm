package com.scrooge.crm.usermanagement.domain.session;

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
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CrmSessionRepository extends JpaRepository<CrmSession, UUID> {

    /**
     * Loads a session together with its owner's current role and status in one
     * round trip.
     *
     * <p>Deliberately one query rather than two. This runs on every protected
     * request across every service, so it carries the whole system's fan-in, and
     * the 50 ms p95 budget is set against a single indexed read.
     *
     * <p>Keyed by {@code origin_jti} alone, served by {@code uq_crm_session_origin_jti}, and
     * unfiltered by status. A terminated or mismatched row must be <em>found</em> so the check
     * can deny it; filtering it out would look like a first request and invite re-creation.
     */
    @Query("""
            select new com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot(
                s.id, s.cognitoSub, s.authenticatedAt, s.lastActivityAt, s.status,
                u.id, u.role, u.status, u.credentialTransitionId)
            from CrmSession s
            join CrmUser u on u.id = s.userId
            where s.originJti = :originJti
            """)
    Optional<AuthorizationSnapshot> findAuthorizationSnapshot(@Param("originJti") String originJti);

    Optional<CrmSession> findByOriginJti(String originJti);

    boolean existsByOriginJti(String originJti);

    /**
     * An actor's session, locked for update, for the final pre-commit recheck.
     *
     * <p>Always taken after the affected user rows, never before: every competing role, status and
     * session mutation follows the same user-then-session order, so none can deadlock against it
     * or slip between the recheck and the commit.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CrmSession s where s.originJti = :originJti")
    Optional<CrmSession> findByOriginJtiForUpdate(@Param("originJti") String originJti);

    /**
     * Advances the inactivity deadline if, and only if, the session is still valid at
     * {@code at}.
     *
     * <p>One conditional statement rather than load-modify-save. A loaded entity is written back
     * whole, so an activity update racing a logout could put {@code ACTIVE} back over a
     * committed {@code TERMINATED}. Here the validity conditions are re-evaluated by the database
     * against the row as it stands when the update runs, so a terminated or expired session can
     * never revive itself, and {@code last_activity_at} never moves backwards.
     *
     * <p>The cutoffs are exclusive and come from {@link SessionPolicy#inactivityCutoff} and
     * {@link SessionPolicy#absoluteCutoff}, which agree with {@link SessionPolicy#evaluate} at
     * the exact boundary.
     *
     * @return 1 if advanced; 0 if the session was no longer valid or had already been advanced
     *         to {@code at} or later by a concurrent request
     */
    @Modifying(flushAutomatically = true)
    @Query("""
            update CrmSession s
            set s.lastActivityAt = :at
            where s.id = :sessionId
              and s.status = com.scrooge.crm.usermanagement.domain.session.SessionStatus.ACTIVE
              and s.lastActivityAt < :at
              and s.lastActivityAt > :inactivityCutoff
              and s.authenticatedAt > :absoluteCutoff
            """)
    int recordQualifyingActivity(
            @Param("sessionId") UUID sessionId,
            @Param("at") Instant at,
            @Param("inactivityCutoff") Instant inactivityCutoff,
            @Param("absoluteCutoff") Instant absoluteCutoff);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CrmSession s where s.id = :sessionId")
    Optional<CrmSession> findByIdForUpdate(@Param("sessionId") UUID sessionId);

    /**
     * Every live session for one user, locked for update.
     *
     * <p>Used by the account-wide terminations — password change, email
     * activation, disable, delete, MFA recovery. Locking existing rows cannot stop a new
     * one being inserted; the user row lock that session establishment takes is what orders a
     * sign-in against these.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CrmSession s where s.userId = :userId and s.status = 'ACTIVE'")
    List<CrmSession> findActiveByUserIdForUpdate(@Param("userId") UUID userId);

    List<CrmSession> findByUserIdAndStatus(UUID userId, SessionStatus status);
}
