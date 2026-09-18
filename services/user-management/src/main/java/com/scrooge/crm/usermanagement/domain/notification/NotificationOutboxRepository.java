package com.scrooge.crm.usermanagement.domain.notification;

import com.scrooge.crm.usermanagement.domain.*;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationOutboxRepository extends JpaRepository<NotificationOutbox, UUID> {

    Optional<NotificationOutbox> findByIdempotencyKey(String idempotencyKey);

    @Query(value = """
            select * from notification_outbox
            where status = 'PENDING' and next_attempt_at <= :now
            order by created_at, id limit :batchSize for update skip locked
            """, nativeQuery = true)
    List<NotificationOutbox> lockDispatchableBatch(@Param("now") Instant now, @Param("batchSize") int batchSize);

    @Query(value = """
            select * from notification_outbox where status = 'CLAIMED' and claimed_at <= :staleBefore
            order by claimed_at, id limit :batchSize for update skip locked
            """, nativeQuery = true)
    List<NotificationOutbox> lockStaleClaims(@Param("staleBefore") Instant staleBefore, @Param("batchSize") int batchSize);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from NotificationOutbox n where n.id = :id")
    Optional<NotificationOutbox> findByIdForUpdate(@Param("id") UUID id);
}
