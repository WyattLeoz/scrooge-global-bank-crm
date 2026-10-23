package com.scrooge.crm.engagementoutreach.domain.engagement;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClientEngagementRepository extends JpaRepository<ClientEngagement, UUID> {

    /**
     * {@code SELECT ... FOR UPDATE}: the per-client write lock (spec §9 step 2). Two logs for the
     * same client run one after the other, so two tabs can't both use the last attempt of a cap.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from ClientEngagement e where e.clientId = :clientId")
    Optional<ClientEngagement> lockForWrite(@Param("clientId") UUID clientId);
}
