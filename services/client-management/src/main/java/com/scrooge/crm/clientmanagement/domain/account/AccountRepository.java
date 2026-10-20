package com.scrooge.crm.clientmanagement.domain.account;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Client Management-owned account repository. Mirrors the query surface of the former Account
 * Management repository so ported behavior is unchanged.
 */
public interface AccountRepository extends JpaRepository<Account, UUID> {

    Page<Account> findByClientIdAndDeletedAtIsNull(UUID clientId, Pageable pageable);

    Page<Account> findByLegalEntityIdAndClientIdAndDeletedAtIsNull(String legalEntityId, UUID clientId, Pageable pageable);

    long countByClientIdAndDeletedAtIsNull(UUID clientId);

    Optional<Account> findByAccountIdAndDeletedAtIsNull(UUID accountId);

    boolean existsByLegalEntityIdAndClientId(String legalEntityId, UUID clientId);

    /**
     * Finds an account regardless of soft-deletion state, so idempotent deletion and replay can
     * resolve a previously deleted record.
     */
    @Query("select a from Account a where a.accountId = :id")
    Optional<Account> findIncludingDeleted(@Param("id") UUID id);
}
