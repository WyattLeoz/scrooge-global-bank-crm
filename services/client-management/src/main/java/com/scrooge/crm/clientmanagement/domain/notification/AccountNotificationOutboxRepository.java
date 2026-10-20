package com.scrooge.crm.clientmanagement.domain.notification;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountNotificationOutboxRepository extends JpaRepository<AccountNotificationOutbox, UUID> {

    Optional<AccountNotificationOutbox> findByDeduplicationKey(String deduplicationKey);

    List<AccountNotificationOutbox> findByAccountIdOrderByOccurredAtAsc(UUID accountId);

    long countByDeliveryState(AccountNotificationDeliveryState deliveryState);

    /** Eligible account notification intents awaiting consolidation onto the email outbox. */
    List<AccountNotificationOutbox> findByDeliveryStateAndAvailableAtLessThanEqualOrderByOccurredAtAsc(
        AccountNotificationDeliveryState deliveryState,
        Instant availableAt,
        Pageable pageable
    );
}
