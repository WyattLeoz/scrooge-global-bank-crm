package com.scrooge.crm.clientmanagement.domain.notification;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BusinessEventOutboxRepository extends JpaRepository<BusinessEventOutbox, UUID> {

    Optional<BusinessEventOutbox> findByDeduplicationKey(String deduplicationKey);

    boolean existsByAggregateId(UUID aggregateId);

    @Query(value = """
        SELECT * FROM business_event_outbox
        WHERE delivery_state = 'PENDING' AND available_at <= :availableAt
        ORDER BY created_at ASC
        LIMIT :batchSize
        FOR UPDATE SKIP LOCKED
        """, nativeQuery = true)
    List<BusinessEventOutbox> lockPendingBatch(@Param("availableAt") Instant availableAt,
        @Param("batchSize") int batchSize);

    List<BusinessEventOutbox> findByDeliveryStateOrderByCreatedAtAsc(String deliveryState);
}
