package com.scrooge.crm.usermanagement.domain;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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
     */
    @Query("""
            select new com.scrooge.crm.usermanagement.domain.AuthorizationSnapshot(
                s.id, u.id, u.role, u.status, u.credentialTransitionId,
                s.status, s.authenticatedAt, s.lastActivityAt)
            from CrmSession s
            join CrmUser u on u.id = s.userId
            where s.originJti = :originJti
              and s.cognitoSub = :cognitoSub
              and s.authenticatedAt = :authenticatedAt
            """)
    Optional<AuthorizationSnapshot> findAuthorizationSnapshot(
            @Param("cognitoSub") String cognitoSub,
            @Param("originJti") String originJti,
            @Param("authenticatedAt") Instant authenticatedAt);

    Optional<CrmSession> findByOriginJti(String originJti);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CrmSession s where s.id = :sessionId")
    Optional<CrmSession> findByIdForUpdate(@Param("sessionId") UUID sessionId);

    /**
     * Every live session for one user, locked for update.
     *
     * <p>Used by the account-wide terminations — password change, email
     * activation, disable, delete, MFA recovery. The lock orders these against a
     * concurrent sign-in so a session cannot slip through between the read and the
     * write.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CrmSession s where s.userId = :userId and s.status = 'ACTIVE'")
    List<CrmSession> findActiveByUserIdForUpdate(@Param("userId") UUID userId);

    List<CrmSession> findByUserIdAndStatus(UUID userId, SessionStatus status);
}
