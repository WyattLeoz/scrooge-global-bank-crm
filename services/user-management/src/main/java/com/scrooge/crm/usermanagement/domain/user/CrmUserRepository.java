package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CrmUserRepository extends JpaRepository<CrmUser, UUID> {

    Optional<CrmUser> findByEmailNormalized(String emailNormalized);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from CrmUser u where u.emailNormalized = :emailNormalized")
    Optional<CrmUser> findByEmailNormalizedForUpdate(@Param("emailNormalized") String emailNormalized);

    Optional<CrmUser> findByCognitoSub(String cognitoSub);

    /**
     * The user a token subject is bound to, locked for update.
     *
     * <p>Taken only when a first protected request establishes a session, never on an ordinary
     * check. The lock serialises concurrent first requests for one user - the second waits, then
     * finds the session the first created - and orders establishment against lifecycle changes
     * that lock the same row, so a session cannot be established for an account being disabled
     * at that moment.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from CrmUser u where u.cognitoSub = :cognitoSub")
    Optional<CrmUser> findByCognitoSubForUpdate(@Param("cognitoSub") String cognitoSub);

    /**
     * Whether this address is already spoken for.
     *
     * <p>Deliberately unfiltered by status. Disabled and soft-deleted accounts
     * keep their reservation, so an address is never handed to a new user. The
     * database enforces the same rule with a unique index; this exists to give a
     * clean error before hitting a constraint violation, not as the guarantee.
     */
    boolean existsByEmailNormalized(String emailNormalized);

    /**
     * The user directory.
     *
     * <p>Excludes deleted accounts. Disabled ones stay visible with their status
     * so an eligible operator can re-enable them, which is exactly why this
     * filters on {@code DELETED} rather than on "not active".
     */
    @Query("select u from CrmUser u where u.status <> com.scrooge.crm.usermanagement.domain.user.AccountStatus.DELETED")
    Page<CrmUser> findDirectory(Pageable pageable);

    /**
     * Directory lookup of one user. Returns empty for a deleted account so a
     * direct-ID request cannot bypass the directory filter.
     */
    @Query("""
            select u from CrmUser u
            where u.id = :id
              and u.status <> com.scrooge.crm.usermanagement.domain.user.AccountStatus.DELETED
            """)
    Optional<CrmUser> findInDirectoryById(@Param("id") UUID id);

    boolean existsByRole(Role role);

    Optional<CrmUser> findByRole(Role role);

    /** Locks affected users in stable UUID order before the actor session lock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from CrmUser u where u.id in :ids order by u.id")
    List<CrmUser> findAllByIdForUpdate(@Param("ids") List<UUID> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from CrmUser u where u.credentialTransitionId = :transitionId")
    Optional<CrmUser> findByCredentialTransitionIdForUpdate(@Param("transitionId") UUID transitionId);
}
