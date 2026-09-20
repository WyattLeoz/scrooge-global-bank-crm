package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Address-ledger access. Claiming code locks this row after users and requests. */
public interface CrmEmailReservationRepository extends JpaRepository<CrmEmailReservation, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from CrmEmailReservation r where r.emailNormalized = :emailNormalized")
    Optional<CrmEmailReservation> findByEmailNormalizedForUpdate(@Param("emailNormalized") String emailNormalized);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from CrmEmailReservation r where r.pendingRequestId = :requestId")
    Optional<CrmEmailReservation> findByPendingRequestIdForUpdate(@Param("requestId") UUID requestId);
}
