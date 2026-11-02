package com.scrooge.crm.usermanagement.domain.session;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;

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
                u.id, u.role, u.status, u.credentialTransitionId, s.pageHiddenAt)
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

    /**
     * Clears the page-hidden mark: a request on this session proves the page did not go away.
     *
     * <p>Native, as every write of the two session-end columns is, because the entity maps them
     * read-only. Conditional, so it writes nothing when there is nothing to clear.
     *
     * @return 1 if a mark was cleared
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            update crm_session set page_hidden_at = null
            where id = :sessionId and page_hidden_at is not null
            """, nativeQuery = true)
    int clearPageHidden(@Param("sessionId") UUID sessionId);

    /**
     * Marks that the page holding this token's session went away, if, and only if, the session is
     * still valid at {@code at} and was established for this token.
     *
     * <p>The validity predicates are {@link #recordQualifyingActivity}'s, so a session that has
     * ended or expired is never marked. It does not touch {@code last_activity_at}: saying the page
     * went away is not activity. A second mark moves the time to the later close.
     *
     * @return 1 if marked; 0 if there is no such valid session
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            update crm_session set page_hidden_at = :at
            where origin_jti = :originJti
              and cognito_sub = :subject
              and authenticated_at = :authenticatedAt
              and status = 'ACTIVE'
              and last_activity_at > :inactivityCutoff
              and authenticated_at > :absoluteCutoff
            """, nativeQuery = true)
    int markPageHidden(
            @Param("originJti") String originJti,
            @Param("subject") String subject,
            @Param("authenticatedAt") Instant authenticatedAt,
            @Param("at") Instant at,
            @Param("inactivityCutoff") Instant inactivityCutoff,
            @Param("absoluteCutoff") Instant absoluteCutoff);

    /**
     * Claims up to {@code limit} sessions that are over but whose end is not yet recorded, locked
     * for update and skipping rows another recorder holds.
     *
     * <p>Over means a deadline has passed: {@code last_activity_at <= now - inactivity} or
     * {@code authenticated_at <= now - absolute}, the inclusive boundaries of
     * {@link SessionPolicy#evaluate}. Such a session can never become valid again, so its end is
     * final. Terminated sessions are not claimed: logout and the account-wide ends have their own
     * audit events. Served by {@code ix_crm_session_end_unrecorded}.
     */
    @Query(value = """
            select * from crm_session
            where status = 'ACTIVE'
              and end_recorded_at is null
              and (last_activity_at <= :inactivityCutoff or authenticated_at <= :absoluteCutoff)
            order by last_activity_at
            limit :limit
            for update skip locked
            """, nativeQuery = true)
    List<CrmSession> claimEndedUnrecorded(
            @Param("inactivityCutoff") Instant inactivityCutoff,
            @Param("absoluteCutoff") Instant absoluteCutoff,
            @Param("limit") int limit);

    /** Records that this session's end has been audited. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            update crm_session set end_recorded_at = :at
            where id = :sessionId and end_recorded_at is null
            """, nativeQuery = true)
    int markEndRecorded(@Param("sessionId") UUID sessionId, @Param("at") Instant at);
}
