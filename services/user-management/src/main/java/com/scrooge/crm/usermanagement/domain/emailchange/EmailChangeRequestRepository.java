package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.notification.NotificationClaimService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationDispatchService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationKey;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutbox;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutboxRepository;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutcome;
import com.scrooge.crm.usermanagement.domain.notification.NotificationPort;
import com.scrooge.crm.usermanagement.domain.notification.NotificationResult;
import com.scrooge.crm.usermanagement.domain.notification.NotificationStatus;
import com.scrooge.crm.usermanagement.domain.notification.NotificationType;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailChangeRequestRepository extends JpaRepository<EmailChangeRequest, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from EmailChangeRequest r where r.id = :id")
    Optional<EmailChangeRequest> findByIdForUpdate(@Param("id") UUID id);

    /** Reads only the current request for the authenticated account, without taking a mutation lock. */
    @Query("""
            select r from EmailChangeRequest r
            where r.userId = :userId and r.status in (
                com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeStatus.PENDING,
                com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeStatus.APPLYING)
            """)
    Optional<EmailChangeRequest> findCurrentByUserId(@Param("userId") UUID userId);

    /** At most one request is PENDING or APPLYING per user, guarded again by the partial unique index. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from EmailChangeRequest r
            where r.userId = :userId
              and r.status in (com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeStatus.PENDING,
                  com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeStatus.APPLYING)
            """)
    Optional<EmailChangeRequest> findCurrentByUserIdForUpdate(@Param("userId") UUID userId);

    /** Locks the originally accepted request so a client retry cannot issue a new code. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from EmailChangeRequest r
            where r.userId = :userId and r.initiationIdempotencyKey = :initiationIdempotencyKey
            """)
    Optional<EmailChangeRequest> findByUserIdAndInitiationIdempotencyKeyForUpdate(
            @Param("userId") UUID userId, @Param("initiationIdempotencyKey") String initiationIdempotencyKey);
}
